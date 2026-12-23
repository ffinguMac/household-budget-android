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
import com.householdbudget.app.domain.CategoryKind
import com.householdbudget.app.domain.autoentry.AutoClassifier
import com.householdbudget.app.domain.autoentry.DutchSplit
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
        val sameKey = logDao.hasSameKeyForContent(
            pkg, n.key, hash, n.postTimeMs - ECHO_WINDOW_MS, n.postTimeMs + ECHO_WINDOW_MS,
        )
        if (sameKey == true) return HandleOutcome.DUPLICATE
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

        val day = Instant.ofEpochMilli(n.postTimeMs).atZone(zoneId).toLocalDate().toEpochDay()
        val entry = AutoEntryEntity(
            logId = logId, packageName = pkg, occurredEpochDay = day, postedAtMs = n.postTimeMs,
            amountMinor = parsed.amountMinor, direction = parsed.direction.name,
            merchant = parsed.displayName, merchantKey = key, status = AutoEntryStatus.PENDING,
        )
        if (sameKey == false || sameKeyTexts.isNotEmpty()) return pending(entry, ReviewReason.DUP_REPOST)
        val learned = if (key.isEmpty()) null else learnedRule(key, parsed.direction.name)
        val decision = AutoClassifier.classify(parsed, "${n.title}\n$body", pkg, watched, learned)
        // A possible transfer only affects the incoming entry; amount and time cannot verify either transaction.
        if (decision != Decision.Ignore && decision != Decision.NeedsReview(ReviewReason.CHARGE) && selfTransfer(entry)) {
            return pending(entry, ReviewReason.SELF_TRANSFER)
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
        register(entry.copy(id = entryDao.insert(entry)), leaf, memo = suggestedMemo(entry))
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
        entryDao.hasChargeEcho(
            e.amountMinor, e.direction, e.packageName,
            e.postedAtMs - CROSS_APP_WINDOW_MS, e.postedAtMs + CROSS_APP_WINDOW_MS,
        )

    private suspend fun selfTransfer(e: AutoEntryEntity): Boolean {
        val opposite = when (e.direction) {
            Direction.IN.name -> Direction.OUT.name
            Direction.OUT.name -> Direction.IN.name
            else -> return false
        }
        return entryDao.hasTransferCandidate(
            e.amountMinor, opposite, e.packageName,
            e.postedAtMs - SELF_TRANSFER_WINDOW_MS, e.postedAtMs + SELF_TRANSFER_WINDOW_MS,
        )
    }

    /** 규칙의 카테고리가 DB에 없으면 규칙이 없는 것으로 본다. */
    private suspend fun learnedRule(key: String, direction: String): LearnedRule? {
        val rule = ruleDao.getByKey(key, direction) ?: return null
        if (rule.askEveryTime) return LearnedRule(rule.categoryId, ask = true)
        val categoryId = rule.categoryId ?: return LearnedRule(null)
        return categoryDao.getById(categoryId)?.let { LearnedRule(it.id) }
    }

    private suspend fun pending(entry: AutoEntryEntity, reason: ReviewReason): HandleOutcome {
        entryDao.insert(entry.copy(status = AutoEntryStatus.PENDING, reason = reason.name))
        return HandleOutcome.PENDING
    }

    /** 거래(출처 AUTO)를 넣고 항목을 REGISTERED로 바꾼다. 등록하는 모든 경로가 여기를 지난다. */
    private suspend fun register(entry: AutoEntryEntity, leaf: CategoryEntity, dutch: DutchSplit? = null, memo: String? = null) {
        val txId = transactionDao.insert(
            TransactionEntity(
                occurredEpochDay = entry.occurredEpochDay,
                amountMinor = dutch?.share(entry.amountMinor) ?: entry.amountMinor,
                kind = leaf.kind, categoryId = leaf.id, memo = txMemo(entry, memo, dutch),
                source = TransactionSource.AUTO,
            ),
        )
        entryDao.update(entry.copy(status = AutoEntryStatus.REGISTERED, transactionId = txId))
    }

    private fun txMemo(entry: AutoEntryEntity, memo: String?, dutch: DutchSplit?): String {
        val base = memo ?: entry.merchant
        return dutch?.memoFor(base) ?: base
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

    /**
     * categoryId == null 이면 기록 안 함. 반환값은 이번에 정리된 항목(누른 항목 먼저)의 정리 전 모습. 대기 중이 아니면 빈 목록.
     * [autoRecord] false = 이 가맹점은 앞으로도 매번 묻는다(고른 카테고리는 추천으로만 남고, 같은 가맹점 대기 항목도 따로 묻는다).
     * [dutch] 지출 카테고리일 때만, 누른 이 한 건의 거래에 내 몫(총액 ÷ 인원수)과 메모 표시를 기록한다. 이때 반환 목록의 첫 항목은
     * 정리 화면에 보여 줄 기록된 몫으로 바뀌어 있다(DB의 대기 항목 금액은 그대로). 기록한 항목의 merchant 는 거래에 적은 메모다.
     * [memo] null = 가맹점 규칙의 메모를 그대로 쓴다. 비우면 가맹점 이름.
     */
    suspend fun resolvePending(
        entryId: Long,
        categoryId: Long?,
        autoRecord: Boolean = true,
        dutch: DutchSplit? = null,
        memo: String? = null,
    ): List<AutoEntryEntity> = mutex.withLock {
        database.withTransaction {
            val entry = entryDao.getById(entryId)?.takeIf { it.status == AutoEntryStatus.PENDING }
                ?: return@withTransaction emptyList()
            val leaf = categoryId?.let { categoryDao.getById(it) ?: error("Category not found: $it") }
            val typed = memo?.trim()
            val ownMemo =
                if (typed == null) suggestedMemo(entry) else typed.takeIf { it.isNotEmpty() && it != entry.merchant }
            val apply: suspend (AutoEntryEntity, DutchSplit?) -> AutoEntryEntity = { e, split ->
                if (leaf == null) {
                    entryDao.update(e.copy(status = AutoEntryStatus.IGNORED))
                    e
                } else {
                    register(e, leaf, split, ownMemo)
                    // 정리 화면에는 실제로 기록된 금액과 메모를 보여 준다.
                    e.copy(amountMinor = split?.share(e.amountMinor) ?: e.amountMinor, merchant = txMemo(e, ownMemo, split))
                }
            }
            // 나누기는 지출 카테고리에서 확인한 이 한 건에만 적용한다(같은 가게의 연쇄 기록·배운 규칙은 전액).
            val shown = apply(entry, dutch?.takeIf { leaf?.kind == CategoryKind.EXPENSE.storage })
            if (entry.merchantKey.isEmpty() || entry.reason !in LEARNABLE_REASONS) return@withTransaction listOf(shown)
            // 기록 안 함은 메모를 새로 배우지 않는다.
            val ruleMemo = if (leaf == null) suggestedMemo(entry) else ownMemo
            upsertRule(entry, categoryId, ask = !autoRecord, memo = ruleMemo)
            if (!autoRecord) return@withTransaction listOf(shown)
            val cascaded = entryDao.listPendingByMerchantKey(entry.merchantKey, entry.direction)
                .filter { it.reason in LEARNABLE_REASONS }
            listOf(shown) + cascaded.map { apply(it, null) }
        }
    }

    /** 이 가맹점에 배운 규칙의 카테고리(기록 안 함 규칙이면 null). */
    suspend fun suggestedCategoryId(entry: AutoEntryEntity): Long? =
        if (entry.merchantKey.isEmpty() || entry.reason == ReviewReason.PERSON_TRANSFER.name) null else ruleDao.getByKey(entry.merchantKey, entry.direction)?.categoryId

    /** 가맹점 규칙에 저장된 메모. 사람에게 오간 돈은 가져오지 않는다. */
    suspend fun suggestedMemo(entry: AutoEntryEntity): String? =
        if (entry.merchantKey.isEmpty() || entry.reason == ReviewReason.PERSON_TRANSFER.name) null else ruleDao.getByKey(entry.merchantKey, entry.direction)?.memo

    private suspend fun upsertRule(entry: AutoEntryEntity, categoryId: Long?, ask: Boolean, memo: String?) {
        ruleDao.upsert(
            MerchantRuleEntity(
                merchantKey = entry.merchantKey, direction = entry.direction, displayName = entry.merchant,
                categoryId = categoryId, updatedAtMs = System.currentTimeMillis(), askEveryTime = ask, memo = memo,
            ),
        )
    }

    /** 배운 규칙 목록에서 "자동 기록 / 매번 물어보기"를 바꾼다. */
    suspend fun setRuleAskEveryTime(merchantKey: String, direction: String, ask: Boolean) =
        ruleDao.setAskEveryTime(merchantKey, direction, ask)

    /** 확인할 거래 화면의 "다음부터 자동 기록" 기본값. 매번 물어보기 규칙이 있는 가맹점만 false. */
    suspend fun autoRecordDefault(entry: AutoEntryEntity): Boolean =
        entry.merchantKey.isEmpty() || ruleDao.getByKey(entry.merchantKey, entry.direction)?.askEveryTime != true

    fun observeRules(): Flow<List<MerchantRuleRow>> = ruleDao.observeAll()

    suspend fun deleteRule(merchantKey: String, direction: String) = ruleDao.deleteByKey(merchantKey, direction)

    suspend fun learnFromCorrection(transactionId: Long, newCategoryId: Long) {
        val entry = entryDao.findByTransactionId(transactionId) ?: return
        // 충전(되살린 것 포함)을 배우면 이후 충전이 모두 등록되어 이중 기록된다. 사람에게 오간 돈은 매번 고른다.
        if (entry.reason in NEVER_LEARNED) return
        // 거래 카테고리를 고쳐도 "매번 물어보기" 설정은 그대로 둔다.
        if (entry.merchantKey.isNotEmpty()) {
            val rule = ruleDao.getByKey(entry.merchantKey, entry.direction)
            upsertRule(entry, newCategoryId, ask = rule?.askEveryTime == true, memo = rule?.memo)
        }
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

        private val LEARNABLE_REASONS = setOf(ReviewReason.UNCLASSIFIED.name, ReviewReason.UNKNOWN_DIRECTION.name, ReviewReason.ASK_EVERY_TIME.name)
        private val NEVER_LEARNED = setOf(
            ReviewReason.RESTORED.name, ReviewReason.PERSON_TRANSFER.name, ReviewReason.CHARGE.name, ReviewReason.SELF_TRANSFER.name,
        )
    }
}
