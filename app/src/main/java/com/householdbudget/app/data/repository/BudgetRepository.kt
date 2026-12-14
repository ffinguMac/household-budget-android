package com.householdbudget.app.data.repository

import androidx.room.withTransaction
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.dao.ArchivedPeriodDao
import com.householdbudget.app.data.local.dao.CategoryBudgetDao
import com.householdbudget.app.data.local.dao.CategoryDao
import com.householdbudget.app.data.local.dao.TransactionDao
import com.householdbudget.app.data.local.entity.ArchivedPeriodEntity
import com.householdbudget.app.data.local.entity.CashEntryEntity
import com.householdbudget.app.data.local.entity.CategoryBudgetEntity
import com.householdbudget.app.data.local.entity.CategoryEntity
import com.householdbudget.app.data.local.entity.RecurringExpenseEntity
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.local.entity.TransactionSource
import com.householdbudget.app.data.local.model.DayTotalRow
import com.householdbudget.app.data.local.model.TransactionWithCategoryRow
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import com.householdbudget.app.domain.BudgetPeriod
import com.householdbudget.app.domain.CategoryKind
import com.householdbudget.app.domain.PeriodResolver
import com.householdbudget.app.domain.category.CustomCategories
import com.householdbudget.app.domain.category.FixedCategories
import com.householdbudget.app.domain.recurring.RecurringSchedule
import java.time.YearMonth
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetRepository(
    private val database: AppDatabase,
    private val transactionDao: TransactionDao,
    private val categoryDao: CategoryDao,
    private val archivedPeriodDao: ArchivedPeriodDao,
    private val categoryBudgetDao: CategoryBudgetDao,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val periodResolver: PeriodResolver = PeriodResolver(),
    private val zoneId: ZoneId = ZoneId.of("Asia/Seoul"),
    private val onAutoRecategorized: suspend (transactionId: Long, categoryId: Long) -> Unit = { _, _ -> },
    private val todayProvider: () -> LocalDate = { LocalDate.now(zoneId) },
) {
    val paydayDom: Flow<Int> = userPreferencesRepository.paydayDom

    private val _today = MutableStateFlow(todayProvider())

    /** 앱 전체의 "오늘". 화면 복귀 때 [refreshToday]로 갱신한다. */
    val today: StateFlow<LocalDate> = _today.asStateFlow()

    fun refreshToday() {
        _today.value = todayProvider()
    }

    /** (월급일, 오늘)로 정한 현재 회계월. */
    val currentPeriod: Flow<BudgetPeriod> =
        combine(paydayDom, today) { dom, day -> periodResolver.periodContaining(day, dom) }
            .distinctUntilChanged()

    /** 0 = 현재 기간, -1 = 직전 기간, +1 = 다음 기간. */
    fun observePeriodAtOffset(offset: Int): Flow<BudgetPeriod> =
        combine(paydayDom, today) { dom, day -> periodResolver.periodAtOffset(day, dom, offset) }
            .distinctUntilChanged()

    fun observeSummaryAtOffset(offset: Int): Flow<HomeSummary> =
        observePeriodAtOffset(offset)
            .flatMapLatest { period ->
                transactionDao
                    .observeBetween(period.startInclusive.toEpochDay(), period.endExclusive.toEpochDay())
                    .map { rows -> HomeSummary(period = period, transactions = rows) }
            }

    /** 처음 설치한 사람에게만 true. 거래가 이미 있으면(업데이트한 사용자) 끝난 것으로 기록하고 false. */
    suspend fun needsFirstRunSetup(): Boolean {
        if (userPreferencesRepository.isFirstRunSetupDone()) return false
        if (transactionDao.countBetween(Long.MIN_VALUE, Long.MAX_VALUE) > 0) {
            userPreferencesRepository.setFirstRunSetupDone(true)
            return false
        }
        return true
    }

    suspend fun finishFirstRunSetup() = userPreferencesRepository.setFirstRunSetupDone(true)

    /** 월 총 예산 (minor). null = 미설정. */
    val monthlyBudgetMinor: Flow<Long?> = userPreferencesRepository.monthlyBudgetMinor

    suspend fun setMonthlyBudgetMinor(value: Long?) {
        userPreferencesRepository.setMonthlyBudgetMinor(value)
    }

    suspend fun setPaydayDom(day: Int) {
        userPreferencesRepository.setPaydayDom(day)
        userPreferencesRepository.clearLastSeenPeriodStart()
    }

    fun observeCategoryBudgets(): Flow<List<CategoryBudgetEntity>> = categoryBudgetDao.observeAll()

    suspend fun setCategoryBudget(categoryId: Long, amountMinor: Long?) {
        if (amountMinor == null) {
            categoryBudgetDao.deleteByCategoryId(categoryId)
        } else {
            require(amountMinor > 0)
            categoryBudgetDao.upsert(
                CategoryBudgetEntity(
                    categoryId = categoryId,
                    monthlyAmountMinor = amountMinor,
                ),
            )
        }
    }

    fun observeArchivedPeriods(): Flow<List<ArchivedPeriodEntity>> = archivedPeriodDao.observeAll()

    suspend fun getArchivedPeriod(id: Long): ArchivedPeriodEntity? = archivedPeriodDao.getById(id)

    fun observeTransactionsInRange(
        startEpochDay: Long,
        endExclusiveEpochDay: Long,
    ): Flow<List<TransactionWithCategoryRow>> =
        transactionDao.observeBetween(startEpochDay, endExclusiveEpochDay)

    /**
     * 월급일 기준 **이전 회계월**들을 스냅샷으로 저장한다.
     */
    suspend fun tryArchiveCompletedPeriods() {
        val dom = userPreferencesRepository.getPaydayDomSnapshot()
        refreshToday()
        val current = periodResolver.periodContaining(today.value, dom)
        val currentStartEx = current.startInclusive.toEpochDay()

        val lastSeen = userPreferencesRepository.getLastSeenPeriodStartSnapshot()
        if (lastSeen == null) {
            userPreferencesRepository.setLastSeenPeriodStart(currentStartEx)
            return
        }
        if (lastSeen == currentStartEx) {
            return
        }

        var candidate = periodResolver.previousPeriod(current, dom)
        // lastSeen 이후에 끝난 기간만 보관. 그 이전은 이미 처리했거나 앱 설치 전.
        repeat(ARCHIVE_MAX_STEPS) {
            val startEx = candidate.startInclusive.toEpochDay()
            val endEx = candidate.endExclusive.toEpochDay()
            if (endEx <= lastSeen) return@repeat
            if (archivedPeriodDao.countByBounds(startEx, endEx) > 0) {
                candidate = periodResolver.previousPeriod(candidate, dom)
                return@repeat
            }
            val agg = transactionDao.aggregateBetween(startEx, endEx)
            archivedPeriodDao.insert(
                ArchivedPeriodEntity(
                    startEpochDay = startEx,
                    endEpochDay = endEx,
                    totalIncomeMinor = agg.incomeMinor,
                    totalExpenseMinor = agg.expenseMinor,
                    totalSavingsMinor = agg.savingsMinor,
                    archivedAtEpochMs = System.currentTimeMillis(),
                ),
            )
            candidate = periodResolver.previousPeriod(candidate, dom)
        }

        userPreferencesRepository.setLastSeenPeriodStart(currentStartEx)
    }

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    fun observeTransactionsInCurrentPeriod(): Flow<List<TransactionWithCategoryRow>> =
        currentPeriod.flatMapLatest { period ->
            transactionDao.observeBetween(
                period.startInclusive.toEpochDay(),
                period.endExclusive.toEpochDay(),
            )
        }

    fun observeHomeSummary(): Flow<HomeSummary> = observeSummaryAtOffset(0)

    // DAO 경계는 양쪽 포함이라 마지막 포함일(endExclusive − 1)을 넘긴다.
    fun observeDayTotalsIn(period: BudgetPeriod): Flow<List<DayTotalRow>> =
        transactionDao.observeDayTotalsBetween(
            period.startInclusive.toEpochDay(),
            period.endExclusive.toEpochDay() - 1,
        )

    fun observeTransactionsOnDay(epochDay: Long): Flow<List<TransactionWithCategoryRow>> =
        transactionDao.observeBetween(epochDay, epochDay + 1)

    /** Expenses a deposit on [epochDay] can settle: the last [SETTLEMENT_LOOKBACK_DAYS] days up to that day. */
    fun observeSettlementCandidates(epochDay: Long): Flow<List<TransactionWithCategoryRow>> =
        transactionDao.observeBetween(epochDay - SETTLEMENT_LOOKBACK_DAYS, epochDay + 1)
            .map { rows -> rows.filter { it.kind == CategoryKind.EXPENSE.storage } }

    suspend fun getTransaction(id: Long): TransactionWithCategoryRow? =
        transactionDao.getWithCategoryById(id)

    suspend fun insertTransaction(
        occurredDate: LocalDate,
        amountMinor: Long,
        categoryId: Long,
        memo: String,
    ): Long {
        require(amountMinor > 0)
        val leaf =
            categoryDao.getById(categoryId)
                ?: error("Category not found: $categoryId")
        val entity =
            TransactionEntity(
                occurredEpochDay = occurredDate.toEpochDay(),
                amountMinor = amountMinor,
                kind = leaf.kind,
                categoryId = leaf.id,
                memo = memo.trim(),
            )
        return transactionDao.insert(entity)
    }

    suspend fun updateTransaction(
        id: Long,
        occurredDate: LocalDate,
        amountMinor: Long,
        categoryId: Long,
        memo: String,
    ) {
        require(amountMinor > 0)
        val existing = transactionDao.getById(id) ?: error("Transaction not found: $id")
        val leaf = categoryDao.getById(categoryId) ?: error("Category not found: $categoryId")
        val updated =
            existing.copy(
                occurredEpochDay = occurredDate.toEpochDay(),
                amountMinor = amountMinor,
                kind = leaf.kind,
                categoryId = leaf.id,
                memo = memo.trim(),
                // Only income can settle an expense.
                settlesTransactionId = existing.settlesTransactionId.takeIf { leaf.kind == CategoryKind.INCOME.storage },
            )
        transactionDao.update(updated)
        if (existing.kind == CategoryKind.EXPENSE.storage && leaf.kind != CategoryKind.EXPENSE.storage) {
            transactionDao.unlinkSettlementsOf(id)
        }
        if (existing.source == TransactionSource.AUTO && existing.categoryId != leaf.id) {
            onAutoRecategorized(id, leaf.id)
        }
    }

    suspend fun deleteTransaction(id: Long) =
        database.withTransaction {
            val existing = transactionDao.getById(id) ?: return@withTransaction
            transactionDao.delete(existing)
            transactionDao.unlinkSettlementsOf(id)
        }

    /** Links income [incomeId] to the expense it repays ([expenseId] null = unlink). Ignored when kinds do not fit. */
    suspend fun setSettlement(incomeId: Long, expenseId: Long?) =
        database.withTransaction {
            val income = transactionDao.getById(incomeId)?.takeIf { it.kind == CategoryKind.INCOME.storage }
                ?: return@withTransaction
            if (expenseId != null && transactionDao.getById(expenseId)?.kind != CategoryKind.EXPENSE.storage) {
                return@withTransaction
            }
            transactionDao.update(income.copy(settlesTransactionId = expenseId))
        }

    /** 지난 기록 한 달(기간)의 거래 수. 삭제 확인 문구용. */
    suspend fun countTransactionsIn(period: ArchivedPeriodEntity): Int =
        transactionDao.countBetween(period.startEpochDay, period.endEpochDay)

    /** 지난 기록 한 달(기간)의 거래·자동 기록 항목과 그 지난 기록을 지운다. 되돌릴 수 없다. 학습한 규칙과 설정은 남긴다. */
    suspend fun deleteArchivedPeriod(period: ArchivedPeriodEntity): ArchiveDeleteResult =
        database.withTransaction {
            val dom = userPreferencesRepository.getPaydayDomSnapshot()
            val current = periodResolver.periodContaining(todayProvider(), dom)
            if (period.startEpochDay < current.endExclusive.toEpochDay() &&
                current.startInclusive.toEpochDay() < period.endEpochDay
            ) return@withTransaction ArchiveDeleteResult.OVERLAPS_CURRENT_PERIOD

            transactionDao.deleteBetween(period.startEpochDay, period.endEpochDay)
            transactionDao.unlinkDanglingSettlements()
            database.autoEntryDao().deleteBetween(period.startEpochDay, period.endEpochDay)
            archivedPeriodDao.deleteById(period.id)
            ArchiveDeleteResult.DELETED
        }

    // ── 비상금: 예산·통계·거래와 따로 둔다. 잔액이 음수가 되는 쓰기는 트랜잭션 안에서 막는다. ──

    fun observeCashBalance(): Flow<Long> = database.cashEntryDao().observeBalance()

    fun observeHasCashEntries(): Flow<Boolean> = database.cashEntryDao().observeHasEntries()

    fun observeCashEntries(): Flow<List<CashEntryEntity>> = database.cashEntryDao().observeAll()

    suspend fun addCashEntry(day: LocalDate, signedAmount: Long, memo: String): CashResult =
        database.withTransaction {
            val dao = database.cashEntryDao()
            val cleanMemo = validCashMemo(signedAmount, memo) ?: return@withTransaction CashResult.INVALID
            if (dao.balance() + signedAmount < 0) return@withTransaction CashResult.OVERDRAWN
            dao.insert(
                CashEntryEntity(
                    occurredEpochDay = day.toEpochDay(), amountMinor = signedAmount, memo = cleanMemo,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
            CashResult.SAVED
        }

    suspend fun updateCashEntry(id: Long, day: LocalDate, signedAmount: Long, memo: String): CashResult =
        database.withTransaction {
            val dao = database.cashEntryDao()
            val old = dao.getById(id) ?: return@withTransaction CashResult.INVALID
            val cleanMemo = validCashMemo(signedAmount, memo) ?: return@withTransaction CashResult.INVALID
            if (dao.balance() - old.amountMinor + signedAmount < 0) return@withTransaction CashResult.OVERDRAWN
            dao.update(old.copy(occurredEpochDay = day.toEpochDay(), amountMinor = signedAmount, memo = cleanMemo))
            CashResult.SAVED
        }

    suspend fun deleteCashEntry(id: Long): CashResult =
        database.withTransaction {
            val dao = database.cashEntryDao()
            val old = dao.getById(id) ?: return@withTransaction CashResult.INVALID
            if (dao.balance() - old.amountMinor < 0) return@withTransaction CashResult.OVERDRAWN
            dao.delete(old)
            CashResult.SAVED
        }

    /** 금액 1..999,999,999,999(부호 무관), 메모 앞뒤 공백 뺀 30자 이하. 맞으면 정리한 메모, 아니면 null. */
    private fun validCashMemo(signedAmount: Long, memo: String): String? {
        if (signedAmount == 0L || signedAmount !in -MAX_CASH_MINOR..MAX_CASH_MINOR) return null
        return memo.trim().takeIf { it.length <= MAX_CASH_MEMO }
    }

    // ── 고정지출: 매달 정한 날에 직접 입력(MANUAL) 거래를 만든다. 그래서 같은 날·같은 금액 알림은 DUP_MANUAL로 확인 필요에 간다. ──

    fun observeRecurringExpenses(): Flow<List<RecurringExpenseEntity>> = database.recurringExpenseDao().observeAll()

    /** [id] null = 새로 추가. [remainingMonths] null = 끝 없음. 저장한 뒤 오늘 기록할 것이 있으면 바로 기록한다. */
    suspend fun saveRecurringExpense(
        id: Long?,
        name: String,
        amountMinor: Long,
        categoryId: Long,
        dayOfMonth: Int,
        remainingMonths: Int?,
    ): RecurringResult {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_RECURRING_NAME || amountMinor !in 1..MAX_CASH_MINOR ||
            dayOfMonth !in 1..31 || (remainingMonths != null && remainingMonths !in 1..MAX_RECURRING_MONTHS)
        ) {
            return RecurringResult.INVALID
        }
        val saved = database.withTransaction {
            val category = categoryDao.getById(categoryId)
            if (category?.parentId == null || category.kind != CategoryKind.EXPENSE.storage) return@withTransaction false
            val dao = database.recurringExpenseDao()
            val today = today.value
            if (id == null) {
                dao.insert(
                    RecurringExpenseEntity(
                        name = cleanName, amountMinor = amountMinor, categoryId = categoryId, dayOfMonth = dayOfMonth,
                        nextEpochDay = RecurringSchedule.firstDue(dayOfMonth, today).toEpochDay(), remainingMonths = remainingMonths,
                    ),
                )
            } else {
                val old = dao.getById(id) ?: return@withTransaction false
                // 날을 바꾸면 아직 기록하지 않은 달(old.next의 달) 안에서 다시 고른다. 이미 기록한 달은 건너뛴다.
                val next =
                    if (old.dayOfMonth == dayOfMonth) old.nextEpochDay
                    else RecurringSchedule.firstDue(
                        dayOfMonth,
                        maxOf(today, YearMonth.from(LocalDate.ofEpochDay(old.nextEpochDay)).atDay(1)),
                    ).toEpochDay()
                dao.update(
                    old.copy(
                        name = cleanName, amountMinor = amountMinor, categoryId = categoryId, dayOfMonth = dayOfMonth,
                        nextEpochDay = next, remainingMonths = remainingMonths,
                    ),
                )
            }
            true
        }
        if (!saved) return RecurringResult.INVALID
        recordDueRecurringExpenses()
        return RecurringResult.SAVED
    }

    /** 앞으로의 기록만 멈춘다. 이미 만든 거래는 그대로 둔다. */
    suspend fun deleteRecurringExpense(id: Long) =
        database.withTransaction {
            val dao = database.recurringExpenseDao()
            dao.getById(id)?.let { dao.delete(it) }
        }

    /** 오늘까지 기록할 고정지출을 거래로 넣는다(빠진 달 포함). 넣은 거래 수. 앱 시작·하루 정리·저장 때 부른다. */
    suspend fun recordDueRecurringExpenses(): Int {
        refreshToday()
        val today = today.value
        return database.withTransaction {
            val dao = database.recurringExpenseDao()
            var inserted = 0
            dao.all().forEach { rule ->
                val due = RecurringSchedule.due(rule.dayOfMonth, LocalDate.ofEpochDay(rule.nextEpochDay), rule.remainingMonths, today)
                if (due.dates.isEmpty()) return@forEach
                val kind = categoryDao.getById(rule.categoryId)?.kind ?: return@forEach
                due.dates.forEach { day ->
                    transactionDao.insert(
                        TransactionEntity(
                            occurredEpochDay = day.toEpochDay(), amountMinor = rule.amountMinor, kind = kind,
                            categoryId = rule.categoryId, memo = rule.name, source = TransactionSource.MANUAL,
                        ),
                    )
                }
                inserted += due.dates.size
                dao.update(rule.copy(nextEpochDay = due.next.toEpochDay(), remainingMonths = due.remaining))
            }
            inserted
        }
    }

    private fun kindOf(c: CategoryEntity): CategoryKind = CategoryKind.fromStorage(c.kind)

    /** 직접 추가 세부 판정은 이 함수 한 곳에서만 한다. */
    private fun isCustomChild(c: CategoryEntity, parent: CategoryEntity?): Boolean =
        c.parentId != null && parent != null && parent.id == c.parentId &&
            !FixedCategories.isFixedChild(kindOf(parent), parent.name, c.name)

    /** 직접 추가 세부면 (항목, 대분류), 아니면 null. */
    private suspend fun customWithParent(id: Long): Pair<CategoryEntity, CategoryEntity>? {
        val c = categoryDao.getById(id) ?: return null
        val parent = c.parentId?.let { categoryDao.getById(it) }
        return if (isCustomChild(c, parent)) c to parent!! else null
    }

    suspend fun addCustomCategory(parentId: Long, rawName: String): CustomCategoryResult =
        database.withTransaction {
            val parent = categoryDao.getById(parentId)
            if (parent == null || parent.parentId != null || !FixedCategories.allowsCustomChildren(kindOf(parent), parent.name)) {
                error("Cannot add custom category under $parentId")
            }
            val siblings = categoryDao.childrenOf(parentId)
            val taken = siblings.map { it.name } + FixedCategories.fixedChildrenOf(kindOf(parent), parent.name)
            CustomCategories.validateName(rawName, taken)?.let { return@withTransaction CustomCategoryResult.Invalid(it) }
            val entity = CategoryEntity(
                name = rawName.trim(),
                kind = parent.kind,
                parentId = parentId,
                sortOrder = (siblings.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                icon = null,
            )
            CustomCategoryResult.Saved(entity.copy(id = categoryDao.insert(entity)))
        }

    suspend fun renameCustomCategory(id: Long, rawName: String): CustomCategoryResult =
        database.withTransaction {
            val (c, parent) = customWithParent(id) ?: error("Not a custom category: $id")
            val taken = categoryDao.childrenOf(parent.id).filter { it.id != id }.map { it.name } +
                FixedCategories.fixedChildrenOf(kindOf(parent), parent.name)
            CustomCategories.validateName(rawName, taken)?.let { return@withTransaction CustomCategoryResult.Invalid(it) }
            val name = rawName.trim()
            categoryDao.rename(id, name)
            CustomCategoryResult.Saved(c.copy(name = name))
        }

    /** 직접 추가 항목이 아니거나 옮길 고정 세부가 없으면 null. */
    suspend fun customCategoryDeletePreview(id: Long): CustomCategoryDeletePreview? {
        val (_, parent) = customWithParent(id) ?: return null
        val kind = kindOf(parent)
        val targets = categoryDao.childrenOf(parent.id).filter { FixedCategories.isFixedChild(kind, parent.name, it.name) }
        if (targets.isEmpty()) return null
        val defaultName = CustomCategories.deleteTargetName(FixedCategories.fixedChildrenOf(kind, parent.name))
        val default = targets.firstOrNull { it.name == defaultName } ?: targets.first()
        return CustomCategoryDeletePreview(targets, default.id, transactionDao.countByCategory(id))
    }

    /** 거래·학습 규칙을 targetId로 옮기고 지운다. 반환값은 옮겨 간 고정 세부. 지우지 않았으면 null. */
    suspend fun deleteCustomCategory(id: Long, targetId: Long): CategoryEntity? =
        database.withTransaction {
            val (_, parent) = customWithParent(id) ?: return@withTransaction null
            val target = categoryDao.getById(targetId)
            if (target == null || target.parentId != parent.id ||
                !FixedCategories.isFixedChild(kindOf(parent), parent.name, target.name)
            ) {
                return@withTransaction null
            }
            transactionDao.moveCategory(id, targetId)
            database.merchantRuleDao().repointCategory(id, targetId)
            database.recurringExpenseDao().repointCategory(id, targetId)
            categoryDao.deleteById(id)
            target
        }

    /** 선택 칩에서 숨길 직접 추가 세부 id. */
    fun observeHiddenCustomCategoryIds(): Flow<Set<Long>> =
        combine(categoryDao.observeAll(), transactionDao.observeLastUsedByCategory(), today) { cats, lastUsed, day ->
            val byId = cats.associateBy { it.id }
            val last = lastUsed.associate { it.categoryId to it.lastEpochDay }
            cats.filter { c ->
                isCustomChild(c, c.parentId?.let(byId::get)) && CustomCategories.isHidden(last[c.id], day.toEpochDay())
            }.mapTo(HashSet()) { it.id }
        }

    companion object {
        private const val ARCHIVE_MAX_STEPS = 48
        private const val SETTLEMENT_LOOKBACK_DAYS = 14L
    }
}

enum class ArchiveDeleteResult { DELETED, OVERLAPS_CURRENT_PERIOD }

data class HomeSummary(
    val period: BudgetPeriod,
    val transactions: List<TransactionWithCategoryRow>,
) {
    val totalIncomeMinor: Long =
        transactions.filter { it.kind == CategoryKind.INCOME.storage }.sumOf { it.amountMinor }

    val totalExpenseMinor: Long =
        transactions.filter { it.kind == CategoryKind.EXPENSE.storage }.sumOf { it.amountMinor }

    val totalSavingsMinor: Long =
        transactions.filter { it.kind == CategoryKind.SAVINGS.storage }.sumOf { it.amountMinor }

    /** 순잉여 = 수입 − 지출 − 저축. */
    val netMinor: Long = totalIncomeMinor - totalExpenseMinor - totalSavingsMinor
}

const val MAX_CASH_MINOR = 999_999_999_999L
const val MAX_CASH_MEMO = 30
const val MAX_RECURRING_NAME = 30
const val MAX_RECURRING_MONTHS = 600

enum class RecurringResult { SAVED, INVALID }

enum class CashResult { SAVED, OVERDRAWN, INVALID }

sealed interface CustomCategoryResult {
    data class Saved(val category: CategoryEntity) : CustomCategoryResult
    data class Invalid(val error: CustomCategories.NameError) : CustomCategoryResult
}

/** 삭제 확인 대화상자용. targets = 같은 대분류의 고정 세부(정렬 순), defaultTargetId = 기본 선택. */
data class CustomCategoryDeletePreview(val targets: List<CategoryEntity>, val defaultTargetId: Long, val transactionCount: Int)
