package com.householdbudget.app.data.repository

import androidx.room.withTransaction
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.entity.AutoEntryEntity
import com.householdbudget.app.data.local.entity.AutoEntryStatus
import com.householdbudget.app.data.local.entity.CategoryEntity
import com.householdbudget.app.data.local.entity.MerchantRuleEntity
import com.householdbudget.app.data.local.entity.NotificationLogEntity
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.local.entity.TransactionSource
import com.householdbudget.app.data.local.model.MerchantRuleRow
import com.householdbudget.app.domain.autoentry.AutoClassifier
import com.householdbudget.app.domain.autoentry.Decision
import com.householdbudget.app.domain.autoentry.Direction
import com.householdbudget.app.domain.autoentry.LearnedRule
import com.householdbudget.app.domain.autoentry.MerchantLabels
import com.householdbudget.app.domain.autoentry.MerchantNormalizer
import com.householdbudget.app.domain.autoentry.NotificationParsers
import com.householdbudget.app.domain.autoentry.ReviewReason
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class IncomingNotification(
    val packageName: String,
    val key: String,
    val postTimeMs: Long,
    val title: String,
    val text: String,
    val bigText: String,
    val isGroupSummary: Boolean = false,
)

/** 예전 이름표 정리에서 바뀐 행 수. */
data class LabelCleanup(val rules: Int, val memos: Int, val entries: Int)

enum class HandleOutcome { NOT_WATCHED, DUPLICATE, LOGGED_ONLY, IGNORED, PENDING, REGISTERED }

class AutoEntryRepository(
    private val database: AppDatabase,
    private val watchedPackages: suspend () -> Set<String>,
    // 뮤텍스 앞의 값싼 사전 검사. 금융 앱이 아닌 알림이 결제 처리를 기다리지 않게 한다.
    private val isCandidate: suspend (String) -> Boolean = { true },
    private val zoneId: ZoneId = ZoneId.of("Asia/Seoul"),
    // 알림 콜백이 겹쳐 와도 "있는지 확인 → 넣기"가 끼어들지 않게 한다. 백업 복원도 같은 것을 쓴다.
    private val mutex: Mutex = Mutex(),
) {
    private val logDao = database.notificationLogDao()
    private val entryDao = database.autoEntryDao()
    private val ruleDao = database.merchantRuleDao()
    private val transactionDao = database.transactionDao()
    private val categoryDao = database.categoryDao()

    suspend fun handleNotification(n: IncomingNotification): HandleOutcome {
        if (!isCandidate(n.packageName)) return HandleOutcome.NOT_WATCHED
        return mutex.withLock { handleLocked(n) }
    }

    private suspend fun handleLocked(n: IncomingNotification): HandleOutcome {
        val watched = watchedPackages()
        if (n.packageName !in watched) return HandleOutcome.NOT_WATCHED
        return database.withTransaction { process(n, watched) }
    }

    private suspend fun process(n: IncomingNotification, watched: Set<String>): HandleOutcome {
        val pkg = n.packageName
        val body = n.bigText.ifEmpty { n.text }
        // 요약 알림은 자식 알림과 해시가 겹쳐 실제 결제를 DUPLICATE로 삼키지 않게 한다.
        val hash = sha256Hex((if (n.isGroupSummary) "summary\n" else "") + "$pkg\n${n.title}\n$body")
        if (logDao.countSimilar(pkg, hash, n.postTimeMs - ECHO_WINDOW_MS, n.postTimeMs + ECHO_WINDOW_MS) > 0) {
            return HandleOutcome.DUPLICATE
        }
        val logId = logDao.insert(
            NotificationLogEntity(
                packageName = pkg, notificationKey = n.key, postTimeMs = n.postTimeMs,
                // 원문은 항목을 만드는 알림만 남긴다(아래 setText).
                title = "", body = "", contentHash = hash,
            ),
        )
        if (logId == -1L) return HandleOutcome.DUPLICATE
        if (n.isGroupSummary) return HandleOutcome.LOGGED_ONLY

        val parsed = NotificationParsers.parse(pkg, n.title, body) ?: return HandleOutcome.LOGGED_ONLY
        // 같은 알림이 제자리에서 갱신(잔액 덧붙음 등)되면 해시가 달라도 같은 거래로 본다.
        // 앞 문구를 품지 않으면 알림 id를 하나만 쓰는 앱의 다른 결제일 수 있어 확인 필요로 보낸다.
        // shortcut: id 고정 앱이 똑같은 문구를 10초~5분 간격으로 두 번 보내면 재게시와 구분 못 해 DUPLICATE로 본다, 원본 로그에서 이런 일이 보이면 고친다.
        val sameKeyTexts = entryDao.textsWithSameNotificationKey(
            pkg, n.key, parsed.amountMinor, parsed.direction.name,
            n.postTimeMs - CROSS_APP_WINDOW_MS, n.postTimeMs + CROSS_APP_WINDOW_MS,
        )
        val newText = "${n.title.take(NotificationParsers.TITLE_CAP)}\n${body.take(NotificationParsers.BODY_CAP)}"
        // 원문을 비운 로그("\n")는 아무 문구에나 들어 있는 것으로 보이므로 빼고 견준다.
        if (sameKeyTexts.any { it.isNotBlank() && it in newText }) return HandleOutcome.DUPLICATE
        // 여기부터는 모든 경로가 auto_entries 행을 만든다.
        logDao.setText(logId, n.title.take(NotificationParsers.TITLE_CAP), body.take(NotificationParsers.BODY_CAP))
        val key = MerchantNormalizer.normalize(parsed.merchant)
        val learned = if (key.isEmpty()) null else learnedRule(key, parsed.direction.name)
        val decision = AutoClassifier.classify(parsed, "${n.title}\n$body", pkg, watched, learned)

        val day = Instant.ofEpochMilli(n.postTimeMs).atZone(zoneId).toLocalDate().toEpochDay()
        val entry = AutoEntryEntity(
            logId = logId, packageName = pkg, occurredEpochDay = day, postedAtMs = n.postTimeMs,
            amountMinor = parsed.amountMinor, direction = parsed.direction.name,
            merchant = parsed.merchant, merchantKey = key, status = AutoEntryStatus.PENDING,
        )
        if (sameKeyTexts.isNotEmpty()) return pending(entry, ReviewReason.DUP_REPOST)
        // shortcut: 카드 결제와 무관한 입금이 다른 앱에서 3분 안에 똑같은 금액으로 오면 둘 다 건너뛰고, 이체 직후 5분 안에 다른 앱이
        // 같은 금액 출금·입금을 알리면 메아리로 보고 건너뛴다. 규칙으로 무시된 출금이 먼저 오면 짝을 못 찾는다. 사용자는 건너뛴 항목에서 되살릴 수 있다.
        if (selfTransfer(entry)) {
            entryDao.insert(entry.copy(status = AutoEntryStatus.IGNORED, reason = ReviewReason.SELF_TRANSFER.name))
            return HandleOutcome.IGNORED
        }
        // 은행 출금과 페이 앱 충전 완료처럼 같은 충전을 두 앱이 알리면 한 번만 묻는다. 건너뛴 항목에서 되살릴 수 있다.
        if (decision == Decision.NeedsReview(ReviewReason.CHARGE) && chargeEcho(entry)) {
            entryDao.insert(entry.copy(status = AutoEntryStatus.IGNORED, reason = ReviewReason.DUP_CROSS_APP.name))
            return HandleOutcome.IGNORED
        }
        val leaf = when (decision) {
            Decision.Ignore -> {
                entryDao.insert(entry.copy(status = AutoEntryStatus.IGNORED))
                return HandleOutcome.IGNORED
            }
            // 모르는 가맹점이라도 다른 앱의 같은 출금·입금이면 DUP_CROSS_APP으로 둬야 일괄 적용 때 두 번 등록되지 않는다.
            // 충전은 CHARGE로 남겨야 뒤이은 같은 금액 결제가 중복으로 잡히지 않는다(countCrossApp이 CHARGE를 뺀다).
            is Decision.NeedsReview -> return pending(
                entry,
                if (decision.reason != ReviewReason.CHARGE && crossAppDuplicate(entry)) ReviewReason.DUP_CROSS_APP else decision.reason,
            )
            is Decision.RegisterById -> categoryDao.getById(decision.categoryId)
            is Decision.RegisterByPath ->
                decision.path.let { categoryDao.findLeafByPath(it.kind.storage, it.parent, it.child) }
        } ?: return pending(entry, ReviewReason.UNCLASSIFIED)

        if (crossAppDuplicate(entry)) return pending(entry, ReviewReason.DUP_CROSS_APP)
        if (transactionDao.countManualMatch(day, parsed.amountMinor, leaf.kind) > 0) {
            return pending(entry, ReviewReason.DUP_MANUAL)
        }
        register(entry.copy(id = entryDao.insert(entry)), leaf)
        return HandleOutcome.REGISTERED
    }

    private suspend fun crossAppDuplicate(e: AutoEntryEntity): Boolean =
        // 취소(REFUND)는 카드 취소 처리가 따로 보므로 뺀다.
        (e.direction == Direction.OUT.name || e.direction == Direction.IN.name) &&
            entryDao.countCrossApp(
                e.direction, e.amountMinor, e.occurredEpochDay, e.packageName,
                e.postedAtMs - CROSS_APP_WINDOW_MS, e.postedAtMs + CROSS_APP_WINDOW_MS,
            ) > 0

    /** 다른 앱이 같은 금액·방향의 충전을 5분 안에 이미 알렸는지(정리 여부 무관). */
    private suspend fun chargeEcho(e: AutoEntryEntity): Boolean =
        entryDao.listSameAmount(e.amountMinor, e.postedAtMs - CROSS_APP_WINDOW_MS, e.postedAtMs + CROSS_APP_WINDOW_MS).any {
            it.packageName != e.packageName && it.direction == e.direction && it.reason == ReviewReason.CHARGE.name
        }

    /**
     * 다른 앱의 반대 방향 같은 금액(내 계좌끼리 옮긴 돈)이면 그쪽과 그 출금의 다른 앱 중복 알림을 건너뛴 항목으로 돌리고 true.
     * 이미 건너뛴 이체의 출금·입금을 다른 앱이 늦게 알린 것(토스 등)과, 건너뛴 출금의 같은 앱 취소도 true.
     */
    private suspend fun selfTransfer(e: AutoEntryEntity): Boolean {
        val skipped = ReviewReason.SELF_TRANSFER.name
        val all = entryDao.listSameAmount(e.amountMinor, e.postedAtMs - CROSS_APP_WINDOW_MS, e.postedAtMs + CROSS_APP_WINDOW_MS)
        val (own, others) = all.partition { it.packageName == e.packageName }
        val close = all.filter { abs(it.postedAtMs - e.postedAtMs) <= SELF_TRANSFER_WINDOW_MS }
        fun List<AutoEntryEntity>.hasSkipped(dir: Direction) = any { it.direction == dir.name && it.reason == skipped }
        // 출금을 이체로 건너뛴 뒤 같은 앱이 취소를 알리면 취소 수입만 남지 않게 함께 건너뛴다.
        if (e.direction == Direction.REFUND.name) return close.filter { it.packageName == e.packageName }.hasSkipped(Direction.OUT)
        // 늦게 온 출금·입금 메아리. 짝의 양쪽이 모두 건너뛰어졌어야 하고(메아리끼리 이어지지 않게), 이 앱의 같은 방향이 이미 건너뛰어졌으면 새 거래다.
        if ((e.direction == Direction.OUT.name || e.direction == Direction.IN.name) &&
            !own.any { it.direction == e.direction && it.reason == skipped } &&
            others.hasSkipped(Direction.OUT) && others.hasSkipped(Direction.IN)
        ) return true
        val opposite = when (e.direction) {
            Direction.IN.name -> Direction.OUT.name
            Direction.OUT.name -> Direction.IN.name
            else -> return false
        }
        // 같은 금액 취소가 가까이 있으면 결제 취소의 입금일 수 있어 예전처럼 둔다.
        if (close.any { it.direction == Direction.REFUND.name }) return false
        val matched = close.firstOrNull {
            it.packageName != e.packageName && it.direction == opposite &&
                it.reason != ReviewReason.RESTORED.name && it.reason != ReviewReason.DUP_CROSS_APP.name &&
                it.reason != ReviewReason.CHARGE.name &&
                (it.status == AutoEntryStatus.REGISTERED || it.status == AutoEntryStatus.PENDING)
        } ?: return false
        val echoes = others.filter {
            it.direction == matched.direction && it.reason == ReviewReason.DUP_CROSS_APP.name &&
                it.status != AutoEntryStatus.IGNORED
        }
        (listOf(matched) + echoes).forEach { m ->
            m.transactionId?.let { transactionDao.getById(it) }?.takeIf { it.source == TransactionSource.AUTO }
                ?.let { transactionDao.delete(it) }
            entryDao.update(m.copy(status = AutoEntryStatus.IGNORED, reason = skipped, transactionId = null))
        }
        return true
    }

    /** 규칙의 카테고리가 DB에 없으면 규칙이 없는 것으로 본다. */
    private suspend fun learnedRule(key: String, direction: String): LearnedRule? {
        val rule = ruleDao.getByKey(key, direction) ?: return null
        val categoryId = rule.categoryId ?: return LearnedRule(null)
        return categoryDao.getById(categoryId)?.let { LearnedRule(it.id) }
    }

    private suspend fun pending(entry: AutoEntryEntity, reason: ReviewReason): HandleOutcome {
        entryDao.insert(entry.copy(status = AutoEntryStatus.PENDING, reason = reason.name))
        return HandleOutcome.PENDING
    }

    /** 거래(출처 AUTO)를 넣고 항목을 REGISTERED로 바꾼다. 등록하는 모든 경로가 여기를 지난다. */
    private suspend fun register(entry: AutoEntryEntity, leaf: CategoryEntity) {
        val txId = transactionDao.insert(
            TransactionEntity(
                occurredEpochDay = entry.occurredEpochDay, amountMinor = entry.amountMinor,
                kind = leaf.kind, categoryId = leaf.id, memo = entry.merchant, source = TransactionSource.AUTO,
            ),
        )
        entryDao.update(entry.copy(status = AutoEntryStatus.REGISTERED, transactionId = txId))
    }

    fun observePending(): Flow<List<AutoEntryEntity>> = entryDao.observeByStatus(AutoEntryStatus.PENDING)

    fun observePendingCount(): Flow<Int> = entryDao.observeCountByStatus(AutoEntryStatus.PENDING)

    fun observeIgnored(): Flow<List<AutoEntryEntity>> = entryDao.observeByStatus(AutoEntryStatus.IGNORED)

    /** 건너뛴 항목을 확인 필요로 되돌린다. RESTORED는 학습 대상이 아니라 충전 문구를 규칙으로 배우지 않는다. */
    suspend fun restoreIgnored(entryId: Long) = mutex.withLock {
        database.withTransaction {
            val entry = entryDao.getById(entryId)?.takeIf { it.status == AutoEntryStatus.IGNORED }
                ?: return@withTransaction
            entryDao.update(entry.copy(status = AutoEntryStatus.PENDING, reason = ReviewReason.RESTORED.name))
        }
    }

    /** categoryId == null 이면 기록 안 함. 반환값은 이번에 정리된 항목(누른 항목 먼저)의 정리 전 모습. 대기 중이 아니면 빈 목록. */
    suspend fun resolvePending(entryId: Long, categoryId: Long?): List<AutoEntryEntity> = mutex.withLock {
        database.withTransaction {
            val entry = entryDao.getById(entryId)?.takeIf { it.status == AutoEntryStatus.PENDING }
                ?: return@withTransaction emptyList()
            val leaf = categoryId?.let { categoryDao.getById(it) ?: error("Category not found: $it") }
            val apply: suspend (AutoEntryEntity) -> Unit = { e ->
                if (leaf == null) entryDao.update(e.copy(status = AutoEntryStatus.IGNORED)) else register(e, leaf)
            }
            apply(entry)
            if (entry.merchantKey.isEmpty() || entry.reason !in LEARNABLE_REASONS) return@withTransaction listOf(entry)
            upsertRule(entry, categoryId)
            val cascaded = entryDao.listPendingByMerchantKey(entry.merchantKey, entry.direction)
                .filter { it.reason in LEARNABLE_REASONS }
            cascaded.forEach { apply(it) }
            listOf(entry) + cascaded
        }
    }

    /** 이 가맹점에 배운 규칙의 카테고리(기록 안 함 규칙이면 null). */
    suspend fun suggestedCategoryId(entry: AutoEntryEntity): Long? =
        if (entry.merchantKey.isEmpty() || entry.reason == ReviewReason.PERSON_TRANSFER.name) null else ruleDao.getByKey(entry.merchantKey, entry.direction)?.categoryId

    private suspend fun upsertRule(entry: AutoEntryEntity, categoryId: Long?) {
        ruleDao.upsert(
            MerchantRuleEntity(
                merchantKey = entry.merchantKey, direction = entry.direction, displayName = entry.merchant,
                categoryId = categoryId, updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    fun observeRules(): Flow<List<MerchantRuleRow>> = ruleDao.observeAll()

    suspend fun deleteRule(merchantKey: String, direction: String) = ruleDao.deleteByKey(merchantKey, direction)

    suspend fun learnFromCorrection(transactionId: Long, newCategoryId: Long) {
        val entry = entryDao.findByTransactionId(transactionId) ?: return
        // 충전(되살린 것 포함)을 배우면 이후 충전이 모두 등록되어 이중 기록된다. 사람에게 오간 돈은 매번 고른다.
        if (entry.reason in NEVER_LEARNED) return
        if (entry.merchantKey.isNotEmpty()) upsertRule(entry, newCategoryId)
    }

    /** 깃발이 없을 때만 정리하고, 정리가 커밋된 뒤에만 깃발을 세운다. */
    suspend fun cleanLegacyLabelsOnce(isDone: suspend () -> Boolean, markDone: suspend () -> Unit) {
        if (isDone()) return
        cleanLegacyLabels()
        markDone()
    }

    /**
     * PR #38 전 파서가 남긴 "가맹점명: 가짜커피" 꼴 가맹점을 값만 남기게 고친다. 다시 돌려도 바뀌는 게 없다.
     * 규칙은 깨끗한 키로 옮기되(이미 있으면 그쪽을 남김), 이름표만 있던 규칙은 지운다. 손으로 쓴 메모는 건드리지 않는다.
     */
    suspend fun cleanLegacyLabels(): LabelCleanup = mutex.withLock {
        database.withTransaction {
            var rules = 0
            for (rule in ruleDao.all()) {
                val raw = rule.displayName.takeIf { MerchantLabels.strip(it) != it }
                    ?: rule.merchantKey.takeIf { MerchantLabels.strip(it) != it }
                    ?: continue
                rules++
                val cleaned = MerchantLabels.strip(raw)
                val newKey = cleaned?.let(MerchantNormalizer::normalize).orEmpty()
                if (newKey != rule.merchantKey) ruleDao.deleteByKey(rule.merchantKey, rule.direction)
                if (newKey.isNotEmpty() && (newKey == rule.merchantKey || ruleDao.getByKey(newKey, rule.direction) == null)) {
                    ruleDao.upsert(rule.copy(merchantKey = newKey, displayName = cleaned!!))
                }
            }
            var memos = 0
            for (tx in transactionDao.all()) {
                if (tx.source != TransactionSource.AUTO || MerchantLabels.strip(tx.memo) == tx.memo) continue
                transactionDao.update(tx.copy(memo = MerchantLabels.strip(tx.memo).orEmpty()))
                memos++
            }
            var entries = 0
            for (e in entryDao.all()) {
                if (MerchantLabels.strip(e.merchant) == e.merchant) continue
                val merchant = MerchantLabels.strip(e.merchant).orEmpty()
                entryDao.update(e.copy(merchant = merchant, merchantKey = MerchantNormalizer.normalize(merchant)))
                entries++
            }
            LabelCleanup(rules, memos, entries)
        }
    }

    /** 지켜보는 금융 앱 알림을 마지막으로 받은 때(중복 제외). 자동 기록이 조용한지 볼 때 쓴다. */
    suspend fun lastFinanceNotificationAt(): Long? = logDao.latestPostTime()

    /** 반환값은 지운 로그 수. 거래는 건드리지 않는다. */
    suspend fun purgeOldLogs(nowMs: Long = System.currentTimeMillis()): Int = database.withTransaction {
        val cutoff = nowMs - TimeUnit.DAYS.toMillis(LOG_RETENTION_DAYS)
        entryDao.deleteResolvedOlderThan(cutoff)
        logDao.clearStaleText(nowMs - LOG_TEXT_RETENTION_MS)
        logDao.deleteOlderThan(cutoff)
    }

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val ECHO_WINDOW_MS = 10_000L
        const val CROSS_APP_WINDOW_MS = 5 * 60_000L
        const val SELF_TRANSFER_WINDOW_MS = 3 * 60_000L
        const val LOG_RETENTION_DAYS = 90L
        // 파서 조정용으로 항목을 만든 알림의 원문을 30일 남긴다(재게시 판별은 ±5분만 읽는다).
        const val LOG_TEXT_RETENTION_MS = 30 * 24 * 60 * 60_000L

        private val LEARNABLE_REASONS = setOf(ReviewReason.UNCLASSIFIED.name, ReviewReason.UNKNOWN_DIRECTION.name)
        private val NEVER_LEARNED = setOf(ReviewReason.RESTORED.name, ReviewReason.PERSON_TRANSFER.name, ReviewReason.CHARGE.name)
    }
}
