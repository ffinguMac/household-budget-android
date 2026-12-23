package com.householdbudget.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.entity.ArchivedPeriodEntity
import com.householdbudget.app.data.local.entity.AutoEntryEntity
import com.householdbudget.app.data.local.entity.CashEntryEntity
import com.householdbudget.app.data.local.entity.CategoryBudgetEntity
import com.householdbudget.app.data.local.entity.CategoryEntity
import com.householdbudget.app.data.local.entity.MerchantRuleEntity
import com.householdbudget.app.data.local.entity.NotificationLogEntity
import com.householdbudget.app.data.local.entity.RecurringExpenseEntity
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.local.entity.TransactionSource
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BackupRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var repo: BackupRepository
    private lateinit var dir: File
    private val lock = Mutex()
    private val now = Instant.parse("2026-11-25T00:00:00Z")

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase.seedCategoriesIfEmpty(db.categoryDao())
        prefs = UserPreferencesRepository(context)
        dir = File(context.filesDir, "backups-test").apply { deleteRecursively() }
        repo = newRepo()
        savedPrefs = BackupCodec.fromJson(repo.exportJson()).getOrThrow().prefs
        savedCursor = prefs.getLastSeenPeriodStartSnapshot()
    }

    private val restoredPrefs = mutableListOf<BackupPrefs>()

    private fun newRepo(appVersion: String = "1.0") = BackupRepository(
        context, db, prefs, lock, dir, appVersion, scope = CoroutineScope(Dispatchers.Default),
        onPrefsRestored = { restoredPrefs += it }, clock = { now },
    )

    private var savedCursor: Long? = null

    // DataStore는 프로세스에 하나라 다른 테스트 클래스로 새지 않게 되돌린다.
    private lateinit var savedPrefs: BackupPrefs

    @After fun tearDown() = runBlocking {
        db.close()
        dir.deleteRecursively()
        with(savedPrefs) {
            prefs.restoreBackupPrefs(paydayDom, monthlyBudgetMinor, reminderEnabled, reminderHour, darkTheme, savedCursor)
        }
    }

    private suspend fun parentId(name: String) = db.categoryDao().all().first { it.name == name && it.parentId == null }.id

    /** 사용자 세부 카테고리·예산·규칙·지난 기록·비상금·설정까지 채운다. */
    private suspend fun seed(): Long {
        val food = parentId("식비")
        val custom = db.categoryDao().insert(CategoryEntity(name = "빵집", kind = "EXPENSE", parentId = food, sortOrder = 99, icon = "🥐"))
        db.transactionDao().insert(TransactionEntity(occurredEpochDay = 20_000, amountMinor = 4_500, kind = "EXPENSE", categoryId = custom, memo = "크루아상"))
        db.transactionDao().insert(
            TransactionEntity(occurredEpochDay = 20_001, amountMinor = 12_000, kind = "EXPENSE", categoryId = custom, source = TransactionSource.AUTO),
        )
        db.categoryBudgetDao().upsert(CategoryBudgetEntity(custom, 50_000, enabled = false))
        db.merchantRuleDao().upsert(MerchantRuleEntity("빵집", "OUT", "동네빵집", custom, 1_000, memo = "아침 빵"))
        db.merchantRuleDao().upsert(MerchantRuleEntity("가짜", "IN", "가짜", null, 2_000))
        db.merchantRuleDao().upsert(MerchantRuleEntity("네이버페이", "OUT", "네이버페이", custom, 3_000, askEveryTime = true))
        db.archivedPeriodDao().insert(ArchivedPeriodEntity(startEpochDay = 19_990, endEpochDay = 20_020, totalIncomeMinor = 1, totalExpenseMinor = 2, totalSavingsMinor = 3, archivedAtEpochMs = 4))
        db.cashEntryDao().insert(CashEntryEntity(occurredEpochDay = 20_000, amountMinor = 30_000, memo = "용돈", createdAtMs = 5))
        db.recurringExpenseDao().insert(RecurringExpenseEntity(name = "빵 정기구독", amountMinor = 9_900, categoryId = custom, dayOfMonth = 31, nextEpochDay = 20_030, remainingMonths = 4))
        db.recurringExpenseDao().insert(RecurringExpenseEntity(name = "월세", amountMinor = 500_000, categoryId = custom, dayOfMonth = 1, nextEpochDay = 20_031, remainingMonths = null))
        prefs.setPaydayDom(10)
        prefs.setMonthlyBudgetMinor(1_500_000)
        prefs.setReminderEnabled(true)
        prefs.setReminderHour(7)
        prefs.setDarkTheme(true)
        return custom
    }

    /** 복원할 때와 똑같이 검사 → 복원. 검사에서 걸리면 아무것도 쓰지 않는다. */
    private suspend fun restoreText(text: String): Result<RestoreResult> =
        BackupCodec.fromJson(text).map { repo.restore(it) }

    private suspend fun scramble() {
        db.transactionDao().all().forEach { db.transactionDao().delete(it) }
        db.cashEntryDao().insert(CashEntryEntity(occurredEpochDay = 1, amountMinor = 7, createdAtMs = 1))
        prefs.setPaydayDom(25)
        prefs.setMonthlyBudgetMinor(null)
        prefs.setReminderEnabled(false)
        prefs.setReminderHour(21)
        prefs.setDarkTheme(false)
    }

    @Test fun roundTrip_restoresEverythingExactly() = runBlocking {
        seed()
        val json = repo.exportJson()
        scramble()
        assertEquals(RestoreResult.RESTORED, restoreText(json).getOrThrow())
        assertEquals(json, repo.exportJson())
        assertEquals(10, prefs.paydayDom.first())
        assertEquals(1_500_000L, prefs.monthlyBudgetMinor.first())
        assertEquals("빵집", db.categoryDao().all().single { it.icon == "🥐" }.name)
    }

    // 고정지출이 생기기 전(v9) 백업도 그대로 복원되고, 고정지출은 비어 있다.
    @Test fun oldBackupWithoutRecurring_restores() = runBlocking {
        seed()
        val old = org.json.JSONObject(repo.exportJson()).apply { remove("recurringExpenses"); put("dbVersion", 9) }.toString()
        assertEquals(RestoreResult.RESTORED, restoreText(old).getOrThrow())
        assertEquals(0, db.recurringExpenseDao().all().size)
        assertEquals(2, db.transactionDao().all().size)
    }

    // 규칙 메모가 생기기 전(v12) 백업은 메모 없이 복원된다.
    @Test fun oldBackupWithoutRuleMemo_restores() = runBlocking {
        seed()
        val old = JSONObject(repo.exportJson()).apply {
            put("dbVersion", 12)
            val rules = getJSONArray("merchantRules")
            for (i in 0 until rules.length()) rules.getJSONObject(i).remove("memo")
        }.toString()
        assertEquals(RestoreResult.RESTORED, restoreText(old).getOrThrow())
        assertEquals(listOf(null, null, null), db.merchantRuleDao().all().map { it.memo })
    }

    private suspend fun seedSettlement(): Pair<Long, Long> {
        val custom = seed()
        val expense = db.transactionDao().all().first { it.categoryId == custom }.id
        val salary = db.categoryDao().findLeafByPath("INCOME", "수입", "월급")!!.id
        val deposit = db.transactionDao().insert(
            TransactionEntity(occurredEpochDay = 20_002, amountMinor = 2_000, kind = "INCOME", categoryId = salary, settlesTransactionId = expense),
        )
        return deposit to expense
    }

    @Test fun roundTrip_keepsSettlementLink() = runBlocking {
        val (deposit, expense) = seedSettlement()
        val json = repo.exportJson()
        scramble()
        assertEquals(RestoreResult.RESTORED, restoreText(json).getOrThrow())
        assertEquals(expense, db.transactionDao().getById(deposit)!!.settlesTransactionId)
        assertEquals(json, repo.exportJson())
    }

    // Backups from before settlement links (v11) have no such key: deposits restore unlinked.
    @Test fun oldBackupWithoutSettlementLink_restoresUnlinked() = runBlocking {
        val (deposit, _) = seedSettlement()
        val old = JSONObject(repo.exportJson()).apply {
            put("dbVersion", 11)
            val txs = getJSONArray("transactions")
            for (i in 0 until txs.length()) txs.getJSONObject(i).remove("settlesTransactionId")
        }.toString()
        assertEquals(RestoreResult.RESTORED, restoreText(old).getOrThrow())
        assertEquals(3, db.transactionDao().all().size)
        assertNull(db.transactionDao().getById(deposit)!!.settlesTransactionId)
    }

    @Test fun settlementLinkToMissingTransaction_isDropped() = runBlocking {
        val (deposit, _) = seedSettlement()
        val text = JSONObject(repo.exportJson()).apply {
            val txs = getJSONArray("transactions")
            for (i in 0 until txs.length()) txs.getJSONObject(i).takeIf { it.getLong("id") == deposit }?.put("settlesTransactionId", 9_999)
        }.toString()
        assertEquals(RestoreResult.RESTORED, restoreText(text).getOrThrow())
        assertNull(db.transactionDao().getById(deposit)!!.settlesTransactionId)
    }

    @Test fun export_hasHeaderAndLeavesOutNotificationsAndDisplayPrivacy() = runBlocking {
        seed()
        prefs.setAmountsHidden(true)
        val root = JSONObject(repo.exportJson())
        assertEquals("household-budget-backup", root.getString("format"))
        assertEquals(1, root.getInt("formatVersion"))
        assertEquals(13, root.getInt("dbVersion"))
        assertEquals("2026-11-25T00:00:00Z", root.getString("exportedAt"))
        assertFalse(root.has("autoEntries") || root.has("notificationLog"))
        assertFalse(root.getJSONObject("prefs").has("amountsHidden"))
        prefs.setAmountsHidden(false)
    }

    private fun autoEntry(txId: Long?, amount: Long, status: String) = AutoEntryEntity(
        logId = 1, packageName = "p", occurredEpochDay = 20_000, postedAtMs = 1, amountMinor = amount, direction = "OUT",
        merchant = "m", merchantKey = "m", status = status, transactionId = txId,
    )

    @Test fun restoreAndUndo_keepLogAndPending_butDetachReusedTransactionIds() = runBlocking {
        seed()
        val autoTx = db.transactionDao().all().single { it.source == TransactionSource.AUTO }
        val source = BackupCodec.fromJson(repo.exportJson()).getOrThrow()
        val foreign = autoTx.copy(occurredEpochDay = autoTx.occurredEpochDay + 1, memo = "다른 거래")
        val replacement = source.copy(transactions = source.transactions.map { if (it.id == foreign.id) foreign else it })
        db.notificationLogDao().insert(NotificationLogEntity(packageName = "p", notificationKey = "k", postTimeMs = 1, title = "t", body = "b", contentHash = "h"))
        val pending = db.autoEntryDao().insert(autoEntry(null, 1_000, "PENDING"))
        val linked = db.autoEntryDao().insert(autoEntry(autoTx.id, autoTx.amountMinor, "REGISTERED"))
        assertEquals(RestoreResult.RESTORED, repo.restore(replacement))
        assertEquals(foreign, db.transactionDao().getById(autoTx.id))
        assertEquals(1, db.notificationLogDao().count())
        assertEquals(1, db.autoEntryDao().observeCountByStatus("PENDING").first())
        assertNotNull(db.autoEntryDao().getById(pending))
        assertEquals(autoEntry(autoTx.id, autoTx.amountMinor, "REGISTERED").copy(id = linked, transactionId = null), db.autoEntryDao().getById(linked))

        val linkedAfterRestore = db.autoEntryDao().insert(autoEntry(foreign.id, foreign.amountMinor, "REGISTERED"))
        assertEquals(RestoreResult.RESTORED, repo.undoRestore())
        assertEquals(autoTx, db.transactionDao().getById(autoTx.id))
        assertEquals(autoEntry(null, foreign.amountMinor, "REGISTERED").copy(id = linkedAfterRestore), db.autoEntryDao().getById(linkedAfterRestore))
        assertEquals(autoEntry(null, 1_000, "PENDING").copy(id = pending), db.autoEntryDao().getById(pending))
        assertEquals(1, db.notificationLogDao().count())
    }

    @Test fun restore_setsArchiveCursorAndResyncsReminder() = runBlocking {
        seed()
        val json = repo.exportJson()
        scramble()
        restoreText(json).getOrThrow()
        assertEquals(20_020L, prefs.getLastSeenPeriodStartSnapshot())
        assertEquals(7, restoredPrefs.last().reminderHour)
        assertTrue(restoredPrefs.last().reminderEnabled)
    }

    @Test fun dbVersionMatchesDatabase() {
        assertEquals(db.openHelper.readableDatabase.version, BackupCodec.DB_VERSION)
    }

    @Test fun asyncExportAndLoad_reportThroughStatus() = runBlocking {
        seed()
        val file = File(dir.apply { mkdirs() }, "out.json")
        repo.exportTo(Uri.fromFile(file))
        assertEquals(BackupStatus.Done(BackupOutcome.EXPORTED), repo.status.first { it is BackupStatus.Done })
        repo.dismissResult()
        repo.load(Uri.fromFile(file))
        val confirm = repo.status.first { it !is BackupStatus.Idle && it !is BackupStatus.Working } as BackupStatus.Confirm
        assertEquals(2, confirm.snapshot.transactions.size)
        repo.confirmRestore(confirm.snapshot)
        assertEquals(BackupStatus.Done(BackupOutcome.RESTORED), repo.status.first { it is BackupStatus.Done })
        assertNotNull(repo.safetyCopy.value)
        file.writeText("{bad")
        repo.load(Uri.fromFile(file))
        assertEquals(
            BackupStatus.Done(BackupOutcome.INVALID_FILE, BackupError.NOT_BACKUP),
            repo.status.first { it is BackupStatus.Done && it.outcome == BackupOutcome.INVALID_FILE },
        )
    }

    @Test fun utf8Export_acceptsTheLimitAndRejectsOneExtraByteBeforeRestore() = runBlocking {
        val original = repo.exportJson()
        val budget = BackupCodec.MAX_BYTES - original.toByteArray(Charsets.UTF_8).size + "1.0".length
        val boundaryVersion = "가".repeat(budget / 3) + "a".repeat(budget % 3)
        val file = File(dir.apply { mkdirs() }, "out.json")
        val uri = Uri.fromFile(file)
        val atLimit = newRepo(boundaryVersion)
        atLimit.exportTo(uri)
        assertEquals(BackupStatus.Done(BackupOutcome.EXPORTED), atLimit.status.first { it is BackupStatus.Done })
        assertEquals(BackupCodec.MAX_BYTES.toLong(), file.length())
        repo.load(uri)
        val loaded = repo.status.first { it is BackupStatus.Confirm || it is BackupStatus.Done }
        assertTrue(loaded is BackupStatus.Confirm)
        val snapshot = (loaded as BackupStatus.Confirm).snapshot
        assertEquals(BackupCodec.fromJson(original).getOrThrow(), snapshot)

        repo.saveSafetyCopy()
        val overLimit = newRepo(boundaryVersion + "a")
        overLimit.exportTo(Uri.fromFile(File(dir, "too-large.json")))
        assertEquals(BackupStatus.Done(BackupOutcome.EXPORT_FAILED), overLimit.status.first { it is BackupStatus.Done })
        val changedPayday = if (snapshot.prefs.paydayDom == 1) 2 else 1
        overLimit.confirmRestore(snapshot.copy(prefs = snapshot.prefs.copy(paydayDom = changedPayday)))
        assertEquals(BackupStatus.Done(BackupOutcome.RESTORE_FAILED), overLimit.status.first { it is BackupStatus.Done })
        assertEquals(snapshot.prefs.paydayDom, prefs.getPaydayDomSnapshot())
        assertEquals(original, repo.safetyFile.readText())
    }

    @Test fun staleSafetyCopy_isDroppedAfterSevenDays() = runBlocking {
        restoreText(repo.exportJson()).getOrThrow()
        repo.refreshSafetyCopy()
        assertNotNull(repo.safetyCopy.value)
        repo.safetyFile.setLastModified(now.toEpochMilli() - BackupRepository.SAFETY_COPY_TTL_MS - 1)
        repo.refreshSafetyCopy()
        assertNull(repo.safetyCopy.value)
        assertFalse(repo.hasSafetyCopy())
    }

    @Test fun idsContinueAboveRestoredMax() = runBlocking {
        val custom = seed()
        val maxTx = db.transactionDao().all().maxOf { it.id }
        val maxCat = db.categoryDao().all().maxOf { it.id }
        val json = repo.exportJson()
        // 새 DB: 시퀀스가 낮은 상태에서 복원해도 새 id가 겹치지 않아야 한다.
        db.close()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase.seedCategoriesIfEmpty(db.categoryDao())
        repo = newRepo()
        restoreText(json).getOrThrow()
        val newTx = db.transactionDao().insert(TransactionEntity(occurredEpochDay = 20_005, amountMinor = 1, kind = "EXPENSE", categoryId = custom))
        val newCat = db.categoryDao().insert(CategoryEntity(name = "새것", kind = "EXPENSE", parentId = parentId("식비"), sortOrder = 0))
        assertTrue(newTx > maxTx)
        assertTrue(newCat > maxCat)
    }

    @Test fun safetyCopyHoldsStateBeforeRestore_andUndoSwaps() = runBlocking {
        seed()
        val before = repo.exportJson()
        scramble()
        val scrambled = repo.exportJson()
        assertFalse(repo.hasSafetyCopy())
        assertNull(repo.undoRestore())
        restoreText(before).getOrThrow()
        assertEquals(scrambled, repo.safetyFile.readText())
        // 되돌리기는 맞바꾸기: 되돌린 뒤 사본은 복원된 상태라 다시 되돌릴 수 있다.
        assertEquals(RestoreResult.RESTORED, repo.undoRestore())
        assertEquals(scrambled, repo.exportJson())
        assertEquals(before, repo.safetyFile.readText())
        assertEquals(RestoreResult.RESTORED, repo.undoRestore())
        assertEquals(before, repo.exportJson())
    }

    @Test fun restore_waitsForSharedLock() = runBlocking {
        val json = repo.exportJson()
        lock.lock()
        val job = async { restoreText(json) }
        delay(300)
        assertFalse(job.isCompleted)
        lock.unlock()
        assertTrue(job.await().isSuccess)
    }

    @Test fun restore_cleansLegacyLabelsAfterLockReleased() = runBlocking {
        val custom = seed()
        db.merchantRuleDao().upsert(MerchantRuleEntity("가맹점명:가짜커피", "OUT", "가맹점명: 가짜커피", custom, 3_000))
        val json = repo.exportJson()
        val autoRepo = com.householdbudget.app.data.repository.AutoEntryRepository(db, { emptySet() }, mutex = lock)
        repo = BackupRepository(
            context, db, prefs, lock, dir, "1.0", scope = CoroutineScope(Dispatchers.Default),
            afterRestore = { autoRepo.cleanLegacyLabels() }, clock = { now },
        )
        assertTrue(restoreText(json).isSuccess)
        assertEquals(custom, db.merchantRuleDao().getByKey("가짜커피", "OUT")!!.categoryId)
        assertNull(db.merchantRuleDao().getByKey("가맹점명:가짜커피", "OUT"))
    }

    @Test fun invalidFiles_areRejectedAndNothingChanges() = runBlocking {
        seed()
        val good = repo.exportJson()
        val state = good
        fun edit(block: JSONObject.() -> Unit) = JSONObject(good).apply(block).toString()
        val firstTx = { o: JSONObject -> o.getJSONArray("transactions").getJSONObject(0) }
        val cases = mapOf(
            "malformed" to ("{not json" to BackupError.NOT_BACKUP),
            "wrong format" to (edit { put("format", "something-else") } to BackupError.NOT_BACKUP),
            "future format" to (edit { put("formatVersion", 2) } to BackupError.NEWER_VERSION),
            "future db" to (edit { put("dbVersion", 14) } to BackupError.NEWER_VERSION),
            "dangling category" to (edit { firstTx(this).put("categoryId", 9_999) } to BackupError.DAMAGED),
            "duplicate tx id" to (edit { getJSONArray("transactions").getJSONObject(1).put("id", firstTx(this).getLong("id")) } to BackupError.DAMAGED),
            "duplicate category id" to (edit { getJSONArray("categories").getJSONObject(1).put("id", getJSONArray("categories").getJSONObject(0).getLong("id")) } to BackupError.DAMAGED),
            "missing parent" to (edit { getJSONArray("categories").getJSONObject(1).put("parentId", 9_999) } to BackupError.DAMAGED),
            "budget dangling" to (edit { getJSONArray("categoryBudgets").getJSONObject(0).put("categoryId", 9_999) } to BackupError.DAMAGED),
            "missing field" to (edit { firstTx(this).remove("amountMinor") } to BackupError.DAMAGED),
            "number as string" to (edit { firstTx(this).put("amountMinor", "4500") } to BackupError.DAMAGED),
            "fraction" to (edit { firstTx(this).put("amountMinor", 1.5) } to BackupError.DAMAGED),
            "negative amount" to (edit { firstTx(this).put("amountMinor", -1) } to BackupError.DAMAGED),
            "huge amount" to (edit { firstTx(this).put("amountMinor", 1_000_000_000_000L) } to BackupError.DAMAGED),
            "bad payday" to (edit { getJSONObject("prefs").put("paydayDom", 32) } to BackupError.DAMAGED),
            "no categories" to (edit { put("categories", org.json.JSONArray()) } to BackupError.DAMAGED),
        )
        for ((name, case) in cases) {
            val (text, expected) = case
            val error = restoreText(text).exceptionOrNull()
            assertEquals(name, expected, (error as? BackupFormatException)?.error)
            assertEquals(name, state, repo.exportJson())
            assertFalse(name, repo.hasSafetyCopy())
        }
    }

    @Test fun tooLargeFile_isRejectedWhileReading() {
        val big = ByteArray(BackupCodec.MAX_BYTES + 1) { ' '.code.toByte() }
        val error = runCatching { BackupCodec.readCapped(ByteArrayInputStream(big)) }.exceptionOrNull()
        assertEquals(BackupError.TOO_LARGE, (error as? BackupFormatException)?.error)
        assertEquals("{}", BackupCodec.readCapped(ByteArrayInputStream("{}".toByteArray())))
    }

    @Test fun unknownFieldsIgnored_andRulesWithMissingCategoryDropped() = runBlocking {
        seed()
        val text = JSONObject(repo.exportJson()).apply {
            put("futureThing", JSONObject().put("x", 1))
            getJSONArray("transactions").getJSONObject(0).put("tags", "새 필드")
            getJSONArray("merchantRules").put(
                JSONObject().put("merchantKey", "없는곳").put("direction", "OUT").put("displayName", "없는곳")
                    .put("categoryId", 9_999).put("updatedAtMs", 1),
            )
        }.toString()
        val snapshot = BackupCodec.fromJson(text).getOrThrow()
        assertEquals(2, snapshot.transactions.size)
        assertEquals(listOf("가짜", "네이버페이", "빵집"), snapshot.merchantRules.map { it.merchantKey }.sorted())
        assertNotNull(restoreText(text).getOrNull())
    }
}
