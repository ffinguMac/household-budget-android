package com.householdbudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.entity.AutoEntryEntity
import com.householdbudget.app.data.local.entity.AutoEntryStatus
import com.householdbudget.app.data.local.entity.MerchantRuleEntity
import com.householdbudget.app.data.local.entity.NotificationLogEntity
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.local.entity.TransactionSource
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import com.householdbudget.app.domain.autoentry.DutchSplit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AutoEntryRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: AutoEntryRepository
    private var watched = setOf(KBANK, CARD)

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase.seedCategoriesIfEmpty(db.categoryDao())
        repo = AutoEntryRepository(db, { watched })
    }

    @After fun tearDown() = db.close()

    private fun n(pkg: String, title: String, body: String, key: String = "k1", at: Long = T0) =
        IncomingNotification(pkg, key, at, title, body, "")

    private suspend fun handle(x: IncomingNotification) = repo.handleNotification(x)

    private suspend fun leafId(kind: String, parent: String, child: String): Long =
        db.categoryDao().findLeafByPath(kind, parent, child)!!.id

    private fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun txCount() = count("transactions")

    private fun strings(sql: String): List<String> =
        db.openHelper.readableDatabase.query(sql).use { c -> List(c.count) { c.moveToNext(); c.getString(0) } }

    private fun logTexts() = strings("SELECT title || body FROM notification_log")

    private fun logHashes() = strings("SELECT content_hash FROM notification_log")

    private suspend fun pending(): List<AutoEntryEntity> = repo.observePending().first()

    private suspend fun lastTx(): TransactionEntity =
        db.transactionDao().getById(
            db.openHelper.readableDatabase.query("SELECT MAX(id) FROM transactions").use { it.moveToFirst(); it.getLong(0) },
        )!!

    private suspend fun shopOut(key: String = "k1", at: Long = T0, amount: String = "30,000") =
        handle(n(KBANK, "출금 ${amount}원", "가짜상회 | 가짜통장(1234)", key, at))

    private suspend fun shopIn(key: String = "k3", at: Long = T0 + 3_600_000) =
        handle(n(KBANK, "입금 50,000원", "가짜상회 | 가짜통장(1234)", key, at))

    private suspend fun flexibleLeaf() = leafId("EXPENSE", "유동 지출", "기본")

    private suspend fun ruleMemo(): String? = db.merchantRuleDao().all().single().memo

    private fun txMemos() = strings("SELECT memo FROM transactions ORDER BY id")

    @Test fun memoIsSavedAndReusedForNextNotification() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, flexibleLeaf(), memo = " 아침 커피 ")
        assertEquals("아침 커피", lastTx().memo)
        assertEquals(HandleOutcome.REGISTERED, shopOut(key = "k2", at = T0 + 86_400_000))
        assertEquals("아침 커피", lastTx().memo)
    }

    @Test fun memoAppliesToOtherPendingOfSameMerchant() = runBlocking {
        shopOut()
        shopOut(key = "k2", at = T0 + 3_600_000)
        repo.resolvePending(pending().first().id, flexibleLeaf(), memo = "아침 커피")
        assertEquals(listOf("아침 커피", "아침 커피"), txMemos())
    }

    @Test fun blankMemoFallsBackToMerchant() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, flexibleLeaf(), memo = "  ")
        assertEquals("가짜상회", lastTx().memo)
        assertNull(ruleMemo())
    }

    @Test fun nullMemoAndSkipKeepRuleMemo() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, flexibleLeaf(), autoRecord = false, memo = "아침 커피")
        shopOut(key = "k2", at = T0 + 86_400_000)
        repo.resolvePending(pending().single().id, flexibleLeaf(), autoRecord = false)
        assertEquals("아침 커피", lastTx().memo)
        assertEquals("아침 커피", ruleMemo())
        shopOut(key = "k3", at = T0 + 2 * 86_400_000)
        repo.resolvePending(pending().single().id, null, autoRecord = false, memo = "다른 메모")
        assertEquals("아침 커피", ruleMemo())
    }

    @Test fun askEveryTimeKeepsMemoAsSuggestion() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, flexibleLeaf(), autoRecord = false, memo = "아침 커피")
        assertEquals(HandleOutcome.PENDING, shopOut(key = "k2", at = T0 + 86_400_000))
        assertEquals("아침 커피", repo.suggestedMemo(pending().single()))
    }

    @Test fun categoryCorrectionKeepsMemo() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, flexibleLeaf(), memo = "아침 커피")
        repo.learnFromCorrection(lastTx().id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals("아침 커피", ruleMemo())
    }

    @Test fun dutchSuffixGoesAfterMemo_butIsNotLearned() = runBlocking {
        shopOut()
        val shown = repo.resolvePending(
            pending().single().id, flexibleLeaf(), dutch = DutchSplit(3, "더치페이"), memo = "회식",
        ).single()
        assertEquals("회식 더치페이", lastTx().memo)
        assertEquals("회식 더치페이", shown.merchant)
        assertEquals("회식", ruleMemo())
    }

    @Test fun notWatched_storesNothing() = runBlocking {
        assertEquals(HandleOutcome.NOT_WATCHED, handle(n("com.other.app", "가짜", "승인 4,500원\n가짜커피")))
        assertEquals(0, count("notification_log"))
        assertEquals(0, count("auto_entries"))
        assertEquals(0, txCount())
    }

    @Test fun lastFinanceNotificationAt_tracksWatchedAppsOnly() = runBlocking {
        assertNull(repo.lastFinanceNotificationAt())
        handle(n(CARD, "가짜카드", "광고 안내", at = T0))
        handle(n(CARD, "가짜카드", "다른 안내", key = "k2", at = T0 + 60_000))
        handle(n("com.other.app", "가짜", "승인 4,500원", at = T0 + 120_000))
        assertEquals(T0 + 60_000, repo.lastFinanceNotificationAt())
    }

    @Test fun noAmount_isLoggedOnly() = runBlocking {
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(n(KBANK, "로그인 알림", "새 기기에서 로그인했어요")))
        assertEquals(1, count("notification_log"))
        assertEquals(0, count("auto_entries"))
    }

    @Test fun groupAccountDeposit_doesNotCreateEntryOrMatchPersonalPurchase() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 30,000원\n가짜커피")))
        val groupDeposit = n(KBANK, "입금 30,000원", "김가짜 | 모임통장(1234)", "group", T0 + 1_000)
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(groupDeposit))
        assertEquals(1, count("auto_entries"))
        assertEquals(1, txCount())

        val personalDeposit = n(KBANK, "입금 30,000원", "김가짜 | 생활통장(5678)", "personal", T0 + 3_600_000)
        assertEquals(HandleOutcome.PENDING, handle(personalDeposit))
        assertEquals("김가짜", pending().single().merchant)
    }

    @Test fun groupAccountInterest_isExcludedButPersonalInterestRegisters() = runBlocking {
        val groupInterest = n(KBANK, "이자 지급 35원", "모임통장(1234)")
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(groupInterest))
        assertEquals(0, count("auto_entries"))

        val personalInterest = n(KBANK, "입금 35원", "예금이자 | 생활통장(5678)", "personal")
        assertEquals(HandleOutcome.REGISTERED, handle(personalInterest))
        assertEquals(1, txCount())
        val tx = lastTx()
        assertEquals(35L, tx.amountMinor)
        assertEquals(leafId("INCOME", "수입", "캐시백/이자"), tx.categoryId)
    }

    @Test fun groupSummary_isLoggedOnly() = runBlocking {
        val summary = IncomingNotification(CARD, "k1", T0, "가짜카드", "승인 4,500원\n가짜커피", "", isGroupSummary = true)
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(summary))
        assertEquals(1, count("notification_log"))
        assertEquals(0, count("auto_entries"))
        assertEquals(0, txCount())
    }

    @Test fun groupSummaryFirst_doesNotSwallowChild() = runBlocking {
        val summary = IncomingNotification(CARD, "s1", T0, "가짜카드", "승인 4,500원\n가짜커피", "", isGroupSummary = true)
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(summary))
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피", "k1", T0 + 1_000)))
        assertEquals(1, txCount())
    }

    @Test fun builtinMerchant_isRegisteredAsAutoTransaction() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피 강남점")))
        assertEquals(1, txCount())
        val tx = lastTx()
        assertEquals(4500L, tx.amountMinor)
        assertEquals("EXPENSE", tx.kind)
        assertEquals(leafId("EXPENSE", "식비", "카페"), tx.categoryId)
        assertEquals("가짜커피 강남점", tx.memo)
        assertEquals(TransactionSource.AUTO, tx.source)
        assertEquals(Instant.ofEpochMilli(T0).atZone(SEOUL).toLocalDate().toEpochDay(), tx.occurredEpochDay)
    }

    @Test fun exactRedelivery_isDuplicate() = runBlocking {
        val x = n(CARD, "가짜카드", "승인 4,500원\n가짜커피")
        assertEquals(HandleOutcome.REGISTERED, handle(x))
        assertEquals(HandleOutcome.DUPLICATE, handle(x))
        assertEquals(1, txCount())
        assertEquals(1, count("notification_log"))
    }

    @Test fun distinctKeyAt10s_goesToReviewAndItsRedeliveryIsDuplicate() = runBlocking {
        val first = n(CARD, "가짜카드", "승인 4,500원\n가짜커피")
        val second = first.copy(key = "k2", postTimeMs = T0 + 10_000)
        assertEquals(HandleOutcome.REGISTERED, handle(first))
        assertEquals(HandleOutcome.PENDING, handle(second))
        assertEquals("DUP_REPOST", pending().single().reason)
        assertEquals(HandleOutcome.DUPLICATE, handle(second))
        assertEquals(1, txCount())
        assertEquals(2, count("notification_log"))
    }

    @Test fun sameContentAfter10s_isNewPayment() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피", "k2", T0 + 11_000)))
        assertEquals(2, txCount())
    }

    @Test fun sameKeyUpdatedText_within5Min_isDuplicate() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피")))
        assertEquals(HandleOutcome.DUPLICATE, handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피 잔액 10,000원", "k1", T0 + 30_000)))
        assertEquals(1, txCount())
        assertEquals(2, count("notification_log"))
        assertEquals(1, count("auto_entries"))
    }

    @Test fun sameKeyDifferentPayment_within5Min_goesToReview() = runBlocking {
        assertEquals(HandleOutcome.PENDING, shopOut(amount = "10,000"))
        repo.resolvePending(pending().single().id, leafId("EXPENSE", "유동 지출", "기본"))
        // 알림 id를 하나만 쓰는 앱: 키는 같지만 다른 결제다.
        val lee = n(KBANK, "출금 10,000원", "이가짜 | 가짜통장(1234)", "k1", T0 + 30_000)
        assertEquals(HandleOutcome.PENDING, handle(lee))
        assertEquals(1, txCount())
        assertEquals(2, count("auto_entries"))
        assertEquals("DUP_REPOST", pending().single().reason)
    }

    @Test fun differentKeySameText_afterEchoWindow_isStillTwoPayments() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피"))
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피", "k2", T0 + 30_000)))
        assertEquals(2, txCount())
    }

    @Test fun unknownMerchant_goesPending_thenLearnsRule() = runBlocking {
        assertEquals(HandleOutcome.PENDING, shopOut())
        assertEquals(0, txCount())
        val p = pending().single()
        assertEquals("UNCLASSIFIED", p.reason)
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        repo.resolvePending(p.id, flexible)
        assertEquals(1, txCount())
        assertEquals("가짜상회", lastTx().memo)
        assertEquals(TransactionSource.AUTO, lastTx().source)
        assertEquals(1, db.merchantRuleDao().count())

        assertEquals(HandleOutcome.REGISTERED, shopOut("k2", T0 + 86_400_000, "20,000"))
        assertEquals(flexible, lastTx().categoryId)
    }

    // 네이버페이처럼 살 때마다 카테고리가 다른 곳: "다음부터 자동 기록"을 끄면 매번 묻고, 지난번 카테고리를 추천한다.
    @Test fun askEveryTime_keepsAsking_andSuggestsLastCategory() = runBlocking {
        shopOut()
        shopOut("k2", T0 + 60_000, "20,000")
        val first = pending().first { it.amountMinor == 30_000L }
        val shopping = leafId("EXPENSE", "쇼핑", "온라인쇼핑")
        repo.resolvePending(first.id, shopping, autoRecord = false)
        assertEquals(1, txCount())
        assertEquals("같은 가맹점의 다른 대기 항목은 한꺼번에 처리하지 않는다", 1, pending().size)

        assertEquals(HandleOutcome.PENDING, shopOut("k3", T0 + 86_400_000, "15,000"))
        val asked = pending().first { it.amountMinor == 15_000L }
        assertEquals("ASK_EVERY_TIME", asked.reason)
        assertEquals(shopping, repo.suggestedCategoryId(asked))

        // 다시 켜면 다음부터 바로 기록한다.
        repo.resolvePending(asked.id, shopping, autoRecord = true)
        assertEquals(HandleOutcome.REGISTERED, shopOut("k4", T0 + 2 * 86_400_000, "9,000"))
        assertEquals(shopping, lastTx().categoryId)
    }

    @Test fun ruleToggle_switchesBetweenAskingAndAuto() = runBlocking {
        shopOut()
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        repo.resolvePending(pending().single().id, flexible)
        repo.setRuleAskEveryTime("가짜상회", "OUT", true)
        assertEquals(HandleOutcome.PENDING, shopOut("k2", T0 + 86_400_000, "20,000"))
        repo.setRuleAskEveryTime("가짜상회", "OUT", false)
        assertEquals(HandleOutcome.REGISTERED, shopOut("k3", T0 + 2 * 86_400_000, "10,000"))
    }

    @Test fun resolveAsIgnore_learnsIgnoreRule() = runBlocking {
        shopOut()
        val p = pending().single()
        repo.resolvePending(p.id, null)
        assertEquals(0, txCount())
        assertEquals(AutoEntryStatus.IGNORED, db.autoEntryDao().getById(p.id)!!.status)
        assertEquals(HandleOutcome.IGNORED, shopOut("k2", T0 + 86_400_000))
        assertEquals(0, txCount())
    }

    @Test fun ruleForOut_doesNotApplyToIncoming() = runBlocking {
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        val allowance = leafId("INCOME", "수입", "용돈")
        shopOut()
        repo.resolvePending(pending().single().id, flexible)
        assertEquals(HandleOutcome.PENDING, shopIn())
        assertEquals(1, txCount())

        repo.resolvePending(pending().single().id, allowance)
        assertEquals(2, db.merchantRuleDao().count())
        assertEquals(HandleOutcome.REGISTERED, shopOut("k4", T0 + 86_400_000))
        assertEquals(flexible, lastTx().categoryId)
        assertEquals(HandleOutcome.REGISTERED, shopIn("k5", T0 + 2 * 86_400_000))
        assertEquals(allowance, lastTx().categoryId)
    }

    @Test fun resolvingOne_doesNotTouchPendingOfOtherDirection() = runBlocking {
        shopOut()
        shopIn()
        val out = pending().single { it.direction == "OUT" }
        repo.resolvePending(out.id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals("IN", pending().single().direction)
    }

    @Test fun emptyMerchant_resolves_withoutRule() = runBlocking {
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "출금 3,000원", "")))
        repo.resolvePending(pending().single().id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals(1, txCount())
        assertEquals(0, db.merchantRuleDao().count())
    }

    @Test fun resolvingOne_appliesToOtherPendingOfSameMerchant() = runBlocking {
        shopOut()
        shopOut("k2", T0 + 86_400_000)
        assertEquals(2, pending().size)
        repo.resolvePending(pending().first().id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals(2, txCount())
        assertEquals(0, pending().size)
        assertEquals(2, count("auto_entries WHERE status = 'REGISTERED'"))
    }

    @Test fun resolvePending_returnsTargetThenCascaded() = runBlocking {
        shopOut()
        shopOut("k2", T0 + 86_400_000)
        val target = pending().last()
        val resolved = repo.resolvePending(target.id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals(2, resolved.size)
        assertEquals(target.id, resolved.first().id)
        assertEquals(0, pending().size)
    }

    @Test fun resolvePending_skip_returnsCascadedToo() = runBlocking {
        shopOut()
        shopOut("k2", T0 + 86_400_000)
        assertEquals(2, repo.resolvePending(pending().first().id, null).size)
    }

    @Test fun resolvePending_duplicateReason_returnsOnlyTarget() = runBlocking {
        insertManualCoffee()
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        val p = pending().single()
        assertEquals(listOf(p.id), repo.resolvePending(p.id, null).map { it.id })
    }

    // ---- 더치페이: 확인한 그 건의 거래에만 내 몫(반올림)을 기록한다
    private val dutch3 = DutchSplit(3, "(3명 더치)")

    @Test fun dutch_recordsMyShareAndMemo_butKeepsTheOriginalEntryAmount() = runBlocking {
        shopOut(amount = "10,001")
        val id = pending().single().id
        repo.resolvePending(id, leafId("EXPENSE", "유동 지출", "기본"), dutch = dutch3)
        assertEquals(3_334L, lastTx().amountMinor)
        assertEquals("가짜상회 (3명 더치)", lastTx().memo)
        assertEquals(10_001L, db.autoEntryDao().getById(id)!!.amountMinor)
    }

    @Test fun dutch_returnsTheRecordedShareForTheDoneScreen() = runBlocking {
        shopOut()
        val shown = repo.resolvePending(pending().single().id, leafId("EXPENSE", "유동 지출", "기본"), dutch = dutch3).single()
        assertEquals(10_000L, shown.amountMinor)
        assertEquals("가짜상회 (3명 더치)", shown.merchant)
    }

    @Test fun dutch_doesNotSplitTheCascadedEntriesOfTheSameMerchant() = runBlocking {
        shopOut()
        shopOut("k2", T0 + 86_400_000)
        repo.resolvePending(pending().first().id, leafId("EXPENSE", "유동 지출", "기본"), dutch = dutch3)
        val amounts = db.transactionDao().all().map { it.amountMinor }.sorted()
        assertEquals(listOf(10_000L, 30_000L), amounts)
    }

    @Test fun dutch_isIgnoredForIncomeCategories() = runBlocking {
        shopIn()
        repo.resolvePending(pending().single().id, leafId("INCOME", "수입", "월급"), dutch = dutch3)
        assertEquals(50_000L, lastTx().amountMinor)
        assertEquals("가짜상회", lastTx().memo)
    }

    @Test fun dutch_skipRecordsNothing() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, null, dutch = dutch3)
        assertEquals(0, txCount())
    }

    @Test fun resolvePending_notPending_returnsEmpty() = runBlocking {
        shopOut()
        val id = pending().single().id
        repo.resolvePending(id, null)
        assertEquals(emptyList<AutoEntryEntity>(), repo.resolvePending(id, null))
        assertEquals(emptyList<AutoEntryEntity>(), repo.resolvePending(9_999L, null))
    }

    @Test fun suggestedCategoryId_returnsLearnedRule_orNull() = runBlocking {
        shopOut()
        val first = pending().single()
        assertNull(repo.suggestedCategoryId(first))
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        repo.resolvePending(first.id, flexible)
        assertEquals(flexible, repo.suggestedCategoryId(first))
        assertNull(repo.suggestedCategoryId(first.copy(merchantKey = "")))
        assertNull(repo.suggestedCategoryId(first.copy(merchantKey = "모르는가게")))
    }

    @Test fun crossApp_sameAmountWithin5Min_secondGoesPending() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 12,000원\n가짜마트")))
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "출금 12,000원", "가짜마트 | 가짜통장(1234)", "k2", T0 + 120_000)))
        assertEquals("DUP_CROSS_APP", pending().single().reason)
        assertEquals(1, txCount())
    }

    @Test fun crossApp_unknownMerchant_resolvingOne_createsOneTransaction() = runBlocking {
        assertEquals(HandleOutcome.PENDING, handle(n(CARD, "가짜카드", "승인 7,000원\n김가짜")))
        assertEquals(HandleOutcome.PENDING, shopOut("k2", T0 + 120_000, "7,000"))
        assertEquals("DUP_CROSS_APP", pending().single { it.packageName == KBANK }.reason)
        repo.resolvePending(pending().single { it.packageName == CARD }.id, leafId("EXPENSE", "유동 지출", "기본"))
        assertEquals(1, txCount())
        assertEquals(KBANK, pending().single().packageName)
    }

    @Test fun crossApp_after5Min_isRegistered() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 12,000원\n가짜마트"))
        assertEquals(HandleOutcome.REGISTERED, handle(n(KBANK, "출금 12,000원", "가짜마트 | 가짜통장(1234)", "k2", T0 + 360_000)))
        assertEquals(2, txCount())
    }

    @Test fun sameApp_sameAmountTwice_bothRegistered() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피")))
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜카페", "k2", T0 + 60_000)))
        assertEquals(2, txCount())
    }

    private suspend fun insertManualCoffee() {
        db.transactionDao().insert(
            TransactionEntity(
                occurredEpochDay = Instant.ofEpochMilli(T0).atZone(SEOUL).toLocalDate().toEpochDay(),
                amountMinor = 4500, kind = "EXPENSE", categoryId = leafId("EXPENSE", "식비", "식사"),
            ),
        )
    }

    @Test fun manualTransactionSameDayAmountKind_goesPending() = runBlocking {
        insertManualCoffee()
        assertEquals(HandleOutcome.PENDING, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피")))
        assertEquals("DUP_MANUAL", pending().single().reason)
        assertEquals(1, txCount())
    }

    @Test fun resolvingDuplicate_doesNotLearnRule() = runBlocking {
        insertManualCoffee()
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        repo.resolvePending(pending().single().id, null)
        assertEquals(0, db.merchantRuleDao().count())
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피", "k2", T0 + 86_400_000)))
    }

    @Test fun charge_asks_andPayAppPaymentStillRegistered() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)")))
        assertEquals("CHARGE", pending().single().reason)
        assertEquals(HandleOutcome.REGISTERED, handle(n(NPAY, "가짜페이", "결제 10,000원\n가짜커피", "k2", T0 + 60_000)))
        assertEquals(1, txCount())
    }

    @Test fun labelledMerchant_memoAndKeyUseValueOnly() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가맹점 명 : 가짜커피")))
        assertEquals("가짜커피", lastTx().memo)
        assertEquals("가짜커피", db.autoEntryDao().findByTransactionId(lastTx().id)!!.merchantKey)
    }

    @Test fun charge_afterSameAmountPayment_staysCharge() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.REGISTERED, handle(n(NPAY, "가짜페이", "결제 10,000원\n가짜커피", "k2")))
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)", "k1", T0 + 30_000)))
        assertEquals("CHARGE", pending().single().reason)
    }

    private suspend fun bankCharge(at: Long = T0) = handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)", "kb$at", at))
    private suspend fun payCharge(at: Long = T0) = handle(n(NPAY, "네이버페이", "네이버페이 충전 10,000원 완료", "np$at", at))

    @Test fun charge_bankFirst_payAppEchoSkipped_andPurchaseStillRegisters() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.PENDING, bankCharge())
        assertEquals(HandleOutcome.IGNORED, payCharge(T0 + 20_000))
        assertEquals("CHARGE", pending().single().reason)
        assertEquals("DUP_CROSS_APP", repo.observeIgnored().first().single().reason)
        assertEquals(HandleOutcome.REGISTERED, handle(n(NPAY, "가짜페이", "결제 10,000원\n가짜커피", "k3", T0 + 40_000)))
        assertEquals(1, txCount())
    }

    @Test fun charge_payAppFirst_bankEchoSkipped_evenAfterResolved() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.PENDING, payCharge())
        repo.resolvePending(pending().single().id, null)              // 먼저 온 충전을 이미 정리했어도
        assertEquals(HandleOutcome.IGNORED, bankCharge(T0 + 20_000))
        assertEquals(emptyList<AutoEntryEntity>(), pending())
        repo.restoreIgnored(repo.observeIgnored().first().single { it.packageName == KBANK }.id)
        assertEquals("RESTORED", pending().single().reason)
    }

    @Test fun charge_otherAppOutsideWindow_isAskedAgain() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.PENDING, bankCharge())
        assertEquals(HandleOutcome.PENDING, payCharge(T0 + AutoEntryRepository.CROSS_APP_WINDOW_MS + 1))
    }

    @Test fun charge_recordedWhenPayAppNotWatched() = runBlocking {
        watched = setOf(KBANK)
        assertEquals(HandleOutcome.REGISTERED, handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)")))
        assertEquals(leafId("EXPENSE", "쇼핑", "간편결제 충전"), lastTx().categoryId)
    }

    @Test fun concurrentIdenticalNotifications_createOneTransaction() = runBlocking {
        val x = n(CARD, "가짜카드", "승인 4,500원\n가짜커피")
        val outcomes = List(20) { async(Dispatchers.Default) { repo.handleNotification(x) } }.awaitAll()
        assertEquals(1, outcomes.count { it == HandleOutcome.REGISTERED })
        assertEquals(19, outcomes.count { it == HandleOutcome.DUPLICATE })
        assertEquals(1, txCount())
    }

    @Test fun purgeOldLogs_keeps90Days() = runBlocking {
        val now = T0
        listOf(91L, 89L).forEachIndexed { i, days ->
            db.notificationLogDao().insert(
                NotificationLogEntity(
                    packageName = KBANK, notificationKey = "k$i", postTimeMs = now - TimeUnit.DAYS.toMillis(days),
                    title = "t", body = "b", contentHash = "h$i",
                ),
            )
        }
        assertEquals(1, repo.purgeOldLogs(now))
        assertEquals(1, count("notification_log"))
    }

    @Test fun unparsedNotification_storesHashOnly() = runBlocking {
        assertEquals(HandleOutcome.LOGGED_ONLY, handle(n(KBANK, "가짜 이벤트", "금액 없는 광고 문구")))
        assertEquals(listOf(""), logTexts())
        assertEquals(64, logHashes().single().length)
    }

    @Test fun groupSummary_storesHashOnly() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피").copy(isGroupSummary = true))
        assertEquals(listOf(""), logTexts())
    }

    @Test fun purge_keepsEntryTextFor30Days_thenClears() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피"))
        repo.purgeOldLogs(T0 + 60_000)
        assertEquals(HandleOutcome.DUPLICATE,
            handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피 잔액 10,000원", "k1", T0 + 90_000)))
        repo.purgeOldLogs(T0 + TimeUnit.DAYS.toMillis(29))                 // 파서 조정용으로 원문 유지
        assertEquals(listOf("가짜카드승인 4,500원 가짜커피"), logTexts().filter { it.isNotEmpty() })
        repo.purgeOldLogs(T0 + AutoEntryRepository.LOG_TEXT_RETENTION_MS + 1)
        assertEquals(setOf(""), logTexts().toSet())
        assertEquals(1, txCount())                                       // 거래는 건드리지 않는다
    }

    @Test fun purge_clearsLegacyTextOfLogsWithoutEntry() = runBlocking {
        db.notificationLogDao().insert(
            NotificationLogEntity(
                packageName = KBANK, notificationKey = "old", postTimeMs = T0,
                title = "가짜 광고", body = "옛 원문", contentHash = "h",
            ),
        )
        repo.purgeOldLogs(T0 + 60_000)
        assertEquals(listOf(""), logTexts())
    }

    @Test fun purge_deletesResolvedEntriesAfter90Days_keepsPendingAndTransactions() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        shopOut("k2")
        repo.purgeOldLogs(T0 + TimeUnit.DAYS.toMillis(91))
        assertEquals(1, count("auto_entries")); assertEquals(1, pending().size); assertEquals(1, txCount())
    }

    @Test fun notCandidate_returnsWithoutWaitingForMutex() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val exactCalls = AtomicInteger()
        repo = AutoEntryRepository(db, { exactCalls.incrementAndGet(); gate.await(); watched }, { it in watched })
        val held = async(Dispatchers.Default) { handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피")) }
        while (exactCalls.get() == 0) delay(5)
        assertEquals(HandleOutcome.NOT_WATCHED,
            withTimeout(1_000) { handle(n("com.other.app", "가짜", "승인 4,500원\n가짜커피")) })
        assertEquals(1, exactCalls.get())
        gate.complete(Unit); assertEquals(HandleOutcome.REGISTERED, held.await())
    }

    @Test fun charge_resolvedOrCorrected_neverLearnsRule_andNextChargeAsksAgain() = runBlocking {
        watched = setOf(KBANK, NPAY)
        handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)"))
        repo.resolvePending(pending().single().id, leafId("EXPENSE", "쇼핑", "간편결제 충전"))
        assertEquals(1, txCount())
        repo.learnFromCorrection(lastTx().id, leafId("EXPENSE", "식비", "간식"))
        assertEquals(0, repo.observeRules().first().size)
        assertEquals(HandleOutcome.PENDING,
            handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)", "k9", T0 + 86_400_000)))
        assertEquals("CHARGE", pending().single().reason)
    }

    @Test fun restoreIgnored_chargeGoesToReview_thenRegisters_withoutLearningRule() = runBlocking {
        watched = setOf(KBANK, NPAY)
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)")))
        repo.resolvePending(pending().single().id, null)              // 기록 안 함 → 건너뛴 항목
        val ignored = repo.observeIgnored().first().single()
        repo.restoreIgnored(ignored.id)
        assertEquals("RESTORED", pending().single().reason)
        assertEquals(emptyList<AutoEntryEntity>(), repo.observeIgnored().first())
        repo.resolvePending(ignored.id, leafId("EXPENSE", "쇼핑", "간편결제 충전"))
        assertEquals(1, txCount()); assertEquals(10_000L, lastTx().amountMinor)
        assertEquals(0, repo.observeRules().first().size)              // 충전 문구를 규칙으로 배우지 않는다
        assertEquals(HandleOutcome.PENDING,
            handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)", "k9", T0 + 86_400_000)))
    }

    @Test fun restoredCharge_correctingCategory_doesNotLearnRule() = runBlocking {
        watched = setOf(KBANK, NPAY)
        handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)"))
        repo.resolvePending(pending().single().id, null)
        val id = repo.observeIgnored().first().single().id
        repo.restoreIgnored(id)
        repo.resolvePending(id, leafId("EXPENSE", "쇼핑", "간편결제 충전"))
        repo.learnFromCorrection(lastTx().id, leafId("EXPENSE", "식비", "간식"))
        assertEquals(0, repo.observeRules().first().size)
        assertEquals(HandleOutcome.PENDING,
            handle(n(KBANK, "출금 10,000원", "네이버페이 충전 | 가짜통장(1234)", "k9", T0 + 86_400_000)))
    }

    @Test fun blankedSameKeyLog_isNotTreatedAsContained() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피"))
        repo.purgeOldLogs(T0 + AutoEntryRepository.LOG_TEXT_RETENTION_MS + 1)   // 원문만 비고 행은 남는다
        assertEquals(HandleOutcome.PENDING,
            handle(n(CARD, "가짜카드", "승인 4,500원 가짜커피 잔액 10,000원", "k1", T0 + 90_000)))
        assertEquals("DUP_REPOST", pending().single().reason)
    }

    @Test fun restoreIgnored_onRegisteredEntry_doesNothing() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        val id = db.openHelper.readableDatabase.query("SELECT id FROM auto_entries").use { it.moveToFirst(); it.getLong(0) }
        repo.restoreIgnored(id)
        assertEquals(0, pending().size); assertEquals(1, txCount())
    }

    @Test fun learnFromCorrection_upsertsRuleForAutoTransaction() = runBlocking {
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        val snack = leafId("EXPENSE", "식비", "간식")
        repo.learnFromCorrection(lastTx().id, snack)
        assertEquals(snack, repo.observeRules().first().single().categoryId)
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피", "k2", T0 + 86_400_000)))
        assertEquals(snack, lastTx().categoryId)
    }

    @Test fun deleteRule_returnsMerchantToBuiltinOrPending() = runBlocking {
        shopOut()
        repo.resolvePending(pending().single().id, leafId("EXPENSE", "유동 지출", "기본"))
        repo.deleteRule("가짜상회", "OUT")
        assertEquals(HandleOutcome.PENDING, shopOut("k2", T0 + 86_400_000))
    }

    @Test fun budgetRepository_editingAutoCategory_callsHook() = runBlocking {
        val calls = mutableListOf<Pair<Long, Long>>()
        val budget = BudgetRepository(
            db, db.transactionDao(), db.categoryDao(), db.archivedPeriodDao(), db.categoryBudgetDao(),
            UserPreferencesRepository(context), onAutoRecategorized = { t, c -> calls += t to c },
        )
        handle(n(CARD, "가짜카드", "승인 4,500원\n가짜커피"))
        val tx = lastTx()
        val day = LocalDate.ofEpochDay(tx.occurredEpochDay)
        budget.updateTransaction(tx.id, day, tx.amountMinor, tx.categoryId, "메모만")
        assertEquals(emptyList<Pair<Long, Long>>(), calls)
        val snack = leafId("EXPENSE", "식비", "간식")
        budget.updateTransaction(tx.id, day, tx.amountMinor, snack, "")
        assertEquals(listOf(tx.id to snack), calls)
        assertEquals(TransactionSource.AUTO, lastTx().source)
    }

    private suspend fun cafeOut(at: Long = T0) = handle(n(CARD, "가짜카드", "승인 100,000원\n가짜커피", "c1", at))

    /** 다른 은행 앱의 이체 출금. */
    private suspend fun transferOut(at: Long = T0, key: String = "c1") =
        handle(n(CARD, "가짜은행", "이체 100,000원\n김가짜", key, at))

    private suspend fun bankIn(at: Long = T0 + 60_000, amount: String = "100,000", key: String = "k9") =
        handle(n(KBANK, "입금 ${amount}원", "김가짜 | 가짜통장(1234)", key, at))

    private suspend fun payEcho(at: Long, pkg: String = NPAY) = handle(n(pkg, "가짜페이", "출금 100,000원\n김가짜", "n$at", at))

    private suspend fun ignored(): List<AutoEntryEntity> = repo.observeIgnored().first()

    @Test fun selfTransfer_outThenIn_preservesFirstPendingEntry() = runBlocking {
        assertEquals(HandleOutcome.PENDING, transferOut())
        val first = pending().single()
        assertEquals("PERSON_TRANSFER", first.reason)
        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals(first, db.autoEntryDao().getById(first.id))
        val incoming = pending().single { it.packageName == KBANK }
        assertEquals("SELF_TRANSFER", incoming.reason)
        assertEquals(emptyList<AutoEntryEntity>(), ignored())
        assertEquals(0, txCount())

        val income = leafId("INCOME", "수입", "기타")
        assertEquals(listOf(incoming), repo.resolvePending(incoming.id, income))
        repo.learnFromCorrection(lastTx().id, income)
        assertEquals(0, db.merchantRuleDao().count())
        assertEquals(listOf(first), pending())
    }

    @Test fun selfTransfer_inThenOut_preservesFirstPendingEntry() = runBlocking {
        // Callbacks can arrive out of timestamp order, including at the window boundary.
        assertEquals(HandleOutcome.PENDING, bankIn(at = T0 + 180_000))
        val first = pending().single()
        assertEquals(HandleOutcome.PENDING, transferOut(T0))
        assertEquals(first, db.autoEntryDao().getById(first.id))
        assertEquals("SELF_TRANSFER", pending().single { it.packageName == CARD }.reason)
        assertEquals(emptyList<AutoEntryEntity>(), ignored())
        assertEquals(0, txCount())
    }

    @Test fun selfTransfer_preservesRegisteredAutoAndPriorCrossAppReview() = runBlocking {
        watched = setOf(KBANK, CARD, NPAY)
        assertEquals(HandleOutcome.REGISTERED, cafeOut())
        val tx = lastTx()
        val registered = db.autoEntryDao().findByTransactionId(tx.id)!!
        assertEquals(HandleOutcome.PENDING, payEcho(T0 + 5_000))
        val crossApp = pending().single()
        assertEquals("DUP_CROSS_APP", crossApp.reason)

        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals("SELF_TRANSFER", pending().single { it.packageName == KBANK }.reason)
        assertEquals(crossApp, db.autoEntryDao().getById(crossApp.id))
        assertEquals(registered, db.autoEntryDao().getById(registered.id))
        assertEquals(tx, db.transactionDao().getById(tx.id))
        assertEquals(1, txCount())
    }

    @Test fun selfTransfer_preservesUserConfirmedAndEditedAutoTransaction() = runBlocking {
        assertEquals(HandleOutcome.PENDING, transferOut())
        val id = pending().single().id
        repo.resolvePending(id, leafId("EXPENSE", "유동 지출", "기본"))
        val edited = lastTx().copy(memo = "직접 고친 메모", amountMinor = 99_000, categoryId = leafId("EXPENSE", "식비", "간식"))
        db.transactionDao().update(edited)
        repo.learnFromCorrection(edited.id, edited.categoryId)
        val first = db.autoEntryDao().getById(id)

        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals("SELF_TRANSFER", pending().single().reason)
        assertEquals(first, db.autoEntryDao().getById(id))
        assertEquals(edited, db.transactionDao().getById(edited.id))
        assertEquals(1, txCount())
    }

    @Test fun selfTransfer_preservesManualTransactionAndItsDuplicateReview() = runBlocking {
        val manual = TransactionEntity(
            occurredEpochDay = Instant.ofEpochMilli(T0).atZone(SEOUL).toLocalDate().toEpochDay(),
            amountMinor = 100_000, kind = "EXPENSE", categoryId = leafId("EXPENSE", "식비", "카페"),
            memo = "직접 기록", source = TransactionSource.MANUAL,
        )
        val manualId = db.transactionDao().insert(manual)
        assertEquals(HandleOutcome.PENDING, cafeOut())
        val first = pending().single()
        assertEquals("DUP_MANUAL", first.reason)
        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals("SELF_TRANSFER", pending().single { it.packageName == KBANK }.reason)
        assertEquals(first, db.autoEntryDao().getById(first.id))
        assertEquals(manual.copy(id = manualId), db.transactionDao().getById(manualId))
        assertEquals(1, txCount())
    }

    @Test fun afterPossibleTransfer_lateEchoUsesOrdinaryCrossAppReview() = runBlocking {
        watched = setOf(KBANK, CARD, NPAY)
        transferOut(T0)
        bankIn(T0 + 10_000)
        assertEquals(HandleOutcome.PENDING, payEcho(T0 + 200_000))
        assertEquals("DUP_CROSS_APP", pending().single { it.packageName == NPAY }.reason)
        assertEquals(emptyList<AutoEntryEntity>(), ignored())
    }

    @Test fun selfTransfer_sameBankTransferWithEcho_notMatched() = runBlocking {
        watched = setOf(KBANK, CARD, NPAY)
        shopOut(amount = "100,000")
        assertEquals(HandleOutcome.PENDING, payEcho(T0 + 5_000))
        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals("DUP_CROSS_APP", pending().single { it.packageName == NPAY }.reason)
        assertEquals("PERSON_TRANSFER", pending().single { it.direction == "IN" }.reason)
        assertEquals(3, pending().size)
    }

    @Test fun afterPossibleTransfer_refundStillRegisters() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, cafeOut())
        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인취소 100,000원\n가짜커피", "c2", T0 + 90_000)))
        assertEquals(2, txCount())
        assertEquals("SELF_TRANSFER", pending().single().reason)
        assertEquals(emptyList<AutoEntryEntity>(), ignored())
    }

    @Test fun selfTransfer_leavesLearnedIgnoreInEffect() = runBlocking {
        assertEquals(HandleOutcome.REGISTERED, cafeOut())
        db.merchantRuleDao().upsert(MerchantRuleEntity("가짜상회", "IN", "가짜상회", null, 0L))
        assertEquals(HandleOutcome.IGNORED, shopIn(at = T0 + 30_000))
        assertNull(ignored().single().reason)
        assertEquals(emptyList<AutoEntryEntity>(), pending())
        assertEquals(1, txCount())
    }

    @Test fun selfTransfer_windowIs180sInclusive() = runBlocking {
        transferOut(T0)
        assertEquals(HandleOutcome.PENDING, bankIn(T0 + 180_000))
        assertEquals("SELF_TRANSFER", pending().single { it.packageName == KBANK }.reason)
        transferOut(T0 + 86_400_000, "c2")
        val outside = T0 + 86_400_000 + 180_001
        assertEquals(HandleOutcome.PENDING, bankIn(outside, key = "k8"))
        assertEquals("PERSON_TRANSFER", pending().single { it.postedAtMs == outside }.reason)
    }

    @Test fun selfTransfer_samePackage_notMatched() = runBlocking {
        shopOut(amount = "100,000")
        assertEquals(HandleOutcome.PENDING, bankIn())
        assertEquals(2, pending().size)
    }

    @Test fun selfTransfer_differentAmount_notMatched() = runBlocking {
        cafeOut()
        assertEquals(HandleOutcome.PENDING, bankIn(amount = "99,000"))
        assertEquals(1, txCount())
        assertEquals(0, ignored().size)
    }

    private suspend fun personOut(key: String, at: Long) = handle(n(KBANK, "출금 30,000원", "김가짜 | 가짜통장(1234)", key, at))

    @Test fun personTransfer_inAndOut_goPending_evenWithRule() = runBlocking {
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        db.merchantRuleDao().upsert(MerchantRuleEntity("김가짜", "OUT", "김가짜", flexible, 0L))   // 예전에 배운 규칙
        assertEquals(HandleOutcome.PENDING, personOut("p1", T0))
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "입금 50,000원", "김가짜 | 가짜통장(1234)", "p2", T0 + 3_600_000)))
        assertEquals(listOf("PERSON_TRANSFER", "PERSON_TRANSFER"), pending().map { it.reason })
        assertEquals(0, txCount())
        assertEquals(1, db.merchantRuleDao().count())   // 지우지는 않는다
        assertNull(repo.suggestedCategoryId(pending().first { it.direction == "OUT" }))
    }

    @Test fun personTransfer_in_suggestsNothing_andNeverAutoRecords() = runBlocking {
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "입금 30,000원", "김가짜 | 가짜통장(1234)", "s1", T0)))
        val incoming = pending().single()
        assertEquals("PERSON_TRANSFER", incoming.reason)
        assertEquals(0, txCount())
        assertNull(repo.suggestedCategoryId(incoming))
        assertEquals(HandleOutcome.PENDING, personOut("s2", T0 + 3_600_000))
        assertNull(repo.suggestedCategoryId(pending().single { it.direction == "OUT" }))
    }

    @Test fun personTransfer_resolve_learnsNothing_andDoesNotCascade() = runBlocking {
        personOut("p1", T0)
        personOut("p2", T0 + 86_400_000)
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        assertEquals(1, repo.resolvePending(pending().first().id, flexible).size)
        assertEquals(1, pending().size)
        assertEquals(0, db.merchantRuleDao().count())
        repo.learnFromCorrection(lastTx().id, leafId("EXPENSE", "식비", "간식"))
        assertEquals(0, db.merchantRuleDao().count())
        assertEquals(HandleOutcome.PENDING, personOut("p3", T0 + 2 * 86_400_000))
    }

    @Test fun cardPaymentAtNameLikeShop_isUnaffected() = runBlocking {
        val flexible = leafId("EXPENSE", "유동 지출", "기본")
        assertEquals(HandleOutcome.PENDING, handle(n(CARD, "가짜카드", "승인 7,000원\n김가짜")))
        assertEquals("UNCLASSIFIED", pending().single().reason)
        repo.resolvePending(pending().single().id, flexible)
        assertEquals(1, db.merchantRuleDao().count())
        assertEquals(HandleOutcome.REGISTERED, handle(n(CARD, "가짜카드", "승인 8,000원\n김가짜", "k2", T0 + 86_400_000)))
    }

    private suspend fun learnIncome(merchant: String = "가짜상회") =
        db.merchantRuleDao().upsert(MerchantRuleEntity(merchant, "IN", merchant, leafId("INCOME", "수입", "기타"), 0L))

    private suspend fun tossIn(at: Long, body: String = "가짜상회", amount: String = "50,000") =
        handle(n(TOSS, "입금 ${amount}원", body, "t$at", at))

    @Test fun crossAppIn_bankThenToss_secondGoesPending() = runBlocking {
        watched = setOf(KBANK, TOSS)
        learnIncome()
        assertEquals(HandleOutcome.REGISTERED, shopIn(at = T0))
        assertEquals(HandleOutcome.PENDING, tossIn(T0 + 30_000))
        assertEquals(TOSS to "DUP_CROSS_APP", pending().single().let { it.packageName to it.reason })
        assertEquals(1, txCount())
    }

    @Test fun crossAppIn_tossThenBank_secondGoesPending() = runBlocking {
        watched = setOf(KBANK, TOSS)
        learnIncome()
        assertEquals(HandleOutcome.REGISTERED, tossIn(T0))
        assertEquals(HandleOutcome.PENDING, shopIn(at = T0 + 30_000))
        assertEquals(KBANK to "DUP_CROSS_APP", pending().single().let { it.packageName to it.reason })
        assertEquals(1, txCount())
    }

    @Test fun crossAppIn_after5Min_bothRegistered() = runBlocking {
        watched = setOf(KBANK, TOSS)
        learnIncome()
        shopIn(at = T0)
        assertEquals(HandleOutcome.REGISTERED, tossIn(T0 + 300_001))
        assertEquals(2, txCount())
    }

    /** 같은 앱의 같은 금액 입금은 예전처럼 따로 센다(재게시·메아리 판별만 적용). */
    @Test fun sameApp_sameAmountInTwice_bothRegistered() = runBlocking {
        learnIncome()
        learnIncome("가짜상점")
        assertEquals(HandleOutcome.REGISTERED, shopIn(at = T0))
        assertEquals(HandleOutcome.REGISTERED, handle(n(KBANK, "입금 50,000원", "가짜상점 | 가짜통장(1234)", "k4", T0 + 60_000)))
        assertEquals(2, txCount())
    }

    @Test fun crossAppIn_personName_onePersonTransferOneDup() = runBlocking {
        watched = setOf(KBANK, TOSS)
        assertEquals(HandleOutcome.PENDING, handle(n(KBANK, "입금 50,000원", "김가짜 | 가짜통장(1234)", "p1", T0)))
        assertEquals(HandleOutcome.PENDING, tossIn(T0 + 20_000, "김가짜"))
        assertEquals(
            listOf(KBANK to "PERSON_TRANSFER", TOSS to "DUP_CROSS_APP"),
            pending().sortedBy { it.postedAtMs }.map { it.packageName to it.reason },
        )
    }

    private suspend fun legacyRule(display: String, categoryId: Long?, direction: String = "OUT", at: Long = 7L) =
        db.merchantRuleDao().upsert(
            MerchantRuleEntity(com.householdbudget.app.domain.autoentry.MerchantNormalizer.normalize(display), direction, display, categoryId, at),
        )

    private suspend fun legacyPending(merchant: String): Long = db.autoEntryDao().insert(
        AutoEntryEntity(
            logId = 1, packageName = CARD, occurredEpochDay = 0, postedAtMs = T0, amountMinor = 4500, direction = "OUT",
            merchant = merchant, merchantKey = com.householdbudget.app.domain.autoentry.MerchantNormalizer.normalize(merchant),
            status = AutoEntryStatus.PENDING, reason = "UNCLASSIFIED",
        ),
    )

    @Test fun labelCleanup_movesRuleToCleanKey_keepingCategory() = runBlocking {
        val cafe = leafId("EXPENSE", "식비", "카페")
        legacyRule("가맹점 명: 가짜커피", cafe, at = 42L)
        assertEquals(LabelCleanup(1, 0, 0), repo.cleanLegacyLabels())
        val rule = db.merchantRuleDao().all().single()
        assertEquals(MerchantRuleEntity("가짜커피", "OUT", "가짜커피", cafe, 42L), rule)
    }

    @Test fun labelCleanup_collisionKeepsExistingCleanRule() = runBlocking {
        val cafe = leafId("EXPENSE", "식비", "카페")
        legacyRule("가짜커피", cafe)
        legacyRule("사용처：가짜커피", null)
        repo.cleanLegacyLabels()
        assertEquals(listOf(MerchantRuleEntity("가짜커피", "OUT", "가짜커피", cafe, 7L)), db.merchantRuleDao().all())
    }

    @Test fun labelCleanup_deletesBareLabelRule() = runBlocking {
        legacyRule("가맹점 명:", leafId("EXPENSE", "식비", "카페"))
        legacyRule("가짜커피", null, direction = "IN")
        repo.cleanLegacyLabels()
        assertEquals(listOf("가짜커피"), db.merchantRuleDao().all().map { it.merchantKey })
    }

    @Test fun labelCleanup_cleansAutoMemoOnly() = runBlocking {
        val cafe = leafId("EXPENSE", "식비", "카페")
        fun tx(memo: String, source: String) = TransactionEntity(occurredEpochDay = 0, amountMinor = 1, kind = "EXPENSE", categoryId = cafe, memo = memo, source = source)
        val auto = db.transactionDao().insert(tx("가맹점명:가짜커피", TransactionSource.AUTO))
        val bare = db.transactionDao().insert(tx("가맹점 명:", TransactionSource.AUTO))
        val manual = db.transactionDao().insert(tx("가맹점명: 손메모", TransactionSource.MANUAL))
        assertEquals(LabelCleanup(0, 2, 0), repo.cleanLegacyLabels())
        assertEquals("가짜커피", db.transactionDao().getById(auto)!!.memo)
        assertEquals("", db.transactionDao().getById(bare)!!.memo)
        assertEquals("가맹점명: 손메모", db.transactionDao().getById(manual)!!.memo)
    }

    @Test fun labelCleanup_pendingEntryThenResolveLearnsCleanKey() = runBlocking {
        val id = legacyPending("가맹점 명: 가짜커피")
        assertEquals(LabelCleanup(0, 0, 1), repo.cleanLegacyLabels())
        val e = db.autoEntryDao().getById(id)!!
        assertEquals("가짜커피", e.merchant)
        assertEquals("가짜커피", e.merchantKey)
        val cafe = leafId("EXPENSE", "식비", "카페")
        repo.resolvePending(id, cafe)
        assertEquals(cafe, db.merchantRuleDao().getByKey("가짜커피", "OUT")!!.categoryId)
        assertEquals("가짜커피", lastTx().memo)
    }

    @Test fun labelCleanup_bareLabelEntryLearnsNothing() = runBlocking {
        val id = legacyPending("가맹점명:")
        repo.cleanLegacyLabels()
        assertEquals("", db.autoEntryDao().getById(id)!!.merchantKey)
        repo.resolvePending(id, leafId("EXPENSE", "식비", "카페"))
        assertEquals(0, db.merchantRuleDao().count())
    }

    @Test fun labelCleanup_secondRunChangesNothing() = runBlocking {
        val cafe = leafId("EXPENSE", "식비", "카페")
        legacyRule("가맹점명: 가짜커피", cafe)
        legacyPending("사용처: 가짜빵")
        db.transactionDao().insert(TransactionEntity(occurredEpochDay = 0, amountMinor = 1, kind = "EXPENSE", categoryId = cafe, memo = "상호: 가짜빵", source = TransactionSource.AUTO))
        assertEquals(LabelCleanup(1, 1, 1), repo.cleanLegacyLabels())
        val rules = db.merchantRuleDao().all()
        val entries = db.autoEntryDao().all()
        val txs = db.transactionDao().all()
        assertEquals(LabelCleanup(0, 0, 0), repo.cleanLegacyLabels())
        assertEquals(rules, db.merchantRuleDao().all())
        assertEquals(entries, db.autoEntryDao().all())
        assertEquals(txs, db.transactionDao().all())
    }

    @Test fun labelCleanupOnce_setsFlagOnlyAfterSuccess() = runBlocking {
        var done = false
        legacyRule("가맹점명: 가짜커피", null)
        legacyPending("사용처: 가짜빵")
        val w = db.openHelper.writableDatabase
        w.execSQL("CREATE TRIGGER fail BEFORE UPDATE ON auto_entries BEGIN SELECT RAISE(ABORT, 'boom'); END")
        assertEquals(true, runCatching { repo.cleanLegacyLabelsOnce({ done }, { done = true }) }.isFailure)
        assertEquals(false, done)
        // 한 트랜잭션이라 앞서 바꾼 것도 되돌아간다.
        assertEquals(listOf("가맹점명:가짜커피"), db.merchantRuleDao().all().map { it.merchantKey })
        w.execSQL("DROP TRIGGER fail")
        repo.cleanLegacyLabelsOnce({ done }, { done = true })
        assertEquals(true, done)
        assertEquals(listOf("가짜커피"), db.merchantRuleDao().all().map { it.merchantKey })
        // 깃발이 서면 다시 돌지 않는다.
        legacyRule("가맹점명: 가짜빵", null)
        repo.cleanLegacyLabelsOnce({ done }, { error("must not run") })
        assertEquals(2, db.merchantRuleDao().count())
    }

    @Test fun labelCleanupOnce_withRealPrefsFlag() = runBlocking {
        val prefs = UserPreferencesRepository(context)
        repo.cleanLegacyLabelsOnce(prefs::isLegacyLabelCleanupDone, prefs::markLegacyLabelCleanupDone)
        assertEquals(true, prefs.isLegacyLabelCleanupDone())
    }

    @Test fun legacyIgnoredSelfTransfer_canStillBeRestored() = runBlocking {
        transferOut()
        val legacy = pending().single().copy(status = AutoEntryStatus.IGNORED, reason = "SELF_TRANSFER")
        db.autoEntryDao().update(legacy)
        assertEquals(listOf(legacy), ignored())
        repo.restoreIgnored(legacy.id)
        assertEquals(legacy.copy(status = AutoEntryStatus.PENDING, reason = "RESTORED"), pending().single())
    }

    companion object {
        const val KBANK = "com.kbankwith.smartbank"
        const val CARD = "com.fake.card"
        const val NPAY = "com.naverfin.payapp"
        const val TOSS = "viva.republica.toss"
        const val T0 = 1_800_000_000_000L
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
