package com.householdbudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.entity.ArchivedPeriodEntity
import com.householdbudget.app.data.local.entity.CategoryEntity
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import com.householdbudget.app.domain.BudgetPeriod
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settlement deposits ("정산금") must not inflate income, and linked ones shrink the expense they repay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SettlementTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: BudgetRepository
    private var meal = 0L
    private var settlement = 0L
    private var salary = 0L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase.seedCategoriesIfEmpty(db.categoryDao())
        meal = db.categoryDao().findLeafByPath("EXPENSE", "식비", "간식")!!.id
        salary = db.categoryDao().findLeafByPath("INCOME", "수입", "월급")!!.id
        val incomeParent = db.categoryDao().all().first { it.kind == "INCOME" && it.parentId == null }.id
        settlement = db.categoryDao().insert(CategoryEntity(name = " 정산금 ", kind = "INCOME", parentId = incomeParent, sortOrder = 9))
        repo = BudgetRepository(
            db, db.transactionDao(), db.categoryDao(), db.archivedPeriodDao(), db.categoryBudgetDao(),
            UserPreferencesRepository(context), todayProvider = { LocalDate.of(2026, 11, 19) },
        )
    }

    @After fun tearDown() = db.close()

    private suspend fun expense(day: Long, amount: Long) =
        db.transactionDao().insert(TransactionEntity(occurredEpochDay = day, amountMinor = amount, kind = "EXPENSE", categoryId = meal))

    private suspend fun income(day: Long, amount: Long, categoryId: Long, settles: Long? = null) =
        db.transactionDao().insert(
            TransactionEntity(occurredEpochDay = day, amountMinor = amount, kind = "INCOME", categoryId = categoryId, settlesTransactionId = settles),
        )

    /** (income, expense) seen by every data entry point: SQL aggregate, day totals, archive, and row-based summary. */
    private suspend fun totals(): List<Pair<Long, Long>> {
        val agg = db.transactionDao().aggregateBetween(S, E)
        val days = db.transactionDao().observeDayTotalsBetween(S, E - 1).first()
        db.archivedPeriodDao().insert(ArchivedPeriodEntity(startEpochDay = S, endEpochDay = E, totalIncomeMinor = 0, totalExpenseMinor = 0, archivedAtEpochMs = 0))
        val archived = db.archivedPeriodDao().observeAll().first().single()
        val summary = HomeSummary(PERIOD, repo.observeTransactionsInRange(S, E).first())
        return listOf(
            agg.incomeMinor to agg.expenseMinor,
            days.sumOf { it.incomeMinor } to days.sumOf { it.expenseMinor },
            archived.totalIncomeMinor to archived.totalExpenseMinor,
            summary.totalIncomeMinor to summary.totalExpenseMinor,
        )
    }

    private fun everywhere(income: Long, expense: Long) = List(4) { income to expense }

    @Test fun linkedDeposit_isNotIncome_andReducesTheExpense() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        income(S + 2, 30_000, settlement, settles = dinner)
        income(S + 3, 2_000_000, salary)
        assertEquals(everywhere(2_000_000, 10_000), totals())
    }

    @Test fun linkedDepositInAnyIncomeCategory_isNotIncome() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        income(S + 2, 30_000, salary, settles = dinner)
        assertEquals(everywhere(0, 10_000), totals())
    }

    @Test fun unlinkedSettlementDeposit_isNotIncome_andLeavesExpense() = runBlocking {
        expense(S + 1, 40_000)
        income(S + 2, 30_000, settlement)
        assertEquals(everywhere(0, 40_000), totals())
    }

    @Test fun overSettlement_clampsExpenseToZero() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        income(S + 2, 30_000, settlement, settles = dinner)
        income(S + 3, 25_000, settlement, settles = dinner)
        expense(S + 4, 5_000)
        assertEquals(everywhere(0, 5_000), totals())
    }

    @Test fun ordinaryIncome_isUnchanged() = runBlocking {
        expense(S + 1, 40_000)
        income(S + 2, 30_000, salary)
        assertEquals(everywhere(30_000, 40_000), totals())
    }

    @Test fun deletingTheExpense_unlinksTheDeposit() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        val deposit = income(S + 2, 30_000, salary, settles = dinner)
        repo.deleteTransaction(dinner)
        assertEquals(null, db.transactionDao().getById(deposit)!!.settlesTransactionId)
        // The deposit was in an ordinary income category, so it counts as income again.
        assertEquals(everywhere(30_000, 0), totals())
    }

    @Test fun deletingAnArchivedPeriod_unlinksDepositsInLaterPeriods() = runBlocking {
        db.archivedPeriodDao().insert(ArchivedPeriodEntity(startEpochDay = S - 30, endEpochDay = S, totalIncomeMinor = 0, totalExpenseMinor = 0, archivedAtEpochMs = 0))
        val oldDinner = expense(S - 1, 40_000)
        val deposit = income(S + 2, 30_000, salary, settles = oldDinner)
        val old = repo.observeArchivedPeriods().first().single()
        assertEquals(ArchiveDeleteResult.DELETED, repo.deleteArchivedPeriod(old))
        assertEquals(null, db.transactionDao().getById(deposit)!!.settlesTransactionId)
        assertEquals(30_000L, db.transactionDao().aggregateBetween(S, E).incomeMinor)
    }

    @Test fun rows_carryNetForTotals_andGrossForDisplayAndEdit() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        val deposit = income(S + 2, 30_000, settlement, settles = dinner)
        val rows = repo.observeTransactionsInRange(S, E).first().associateBy { it.id }
        assertEquals(listOf(10_000L, 40_000L, 30_000L), rows.getValue(dinner).let { listOf(it.amountMinor, it.grossAmountMinor, it.settledMinor) })
        assertEquals(listOf(0L, 30_000L, 0L), rows.getValue(deposit).let { listOf(it.amountMinor, it.grossAmountMinor, it.settledMinor) })
        assertEquals(dinner, rows.getValue(deposit).settlesTransactionId)
        assertEquals(40_000L, repo.getTransaction(dinner)!!.grossAmountMinor)
    }

    @Test fun setSettlement_linksOnlyIncomeToExpense() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        val deposit = income(S + 2, 30_000, salary)
        val other = income(S + 3, 1_000, salary)
        repo.setSettlement(deposit, other)
        assertEquals(null, db.transactionDao().getById(deposit)!!.settlesTransactionId)
        repo.setSettlement(dinner, dinner)
        assertEquals(null, db.transactionDao().getById(dinner)!!.settlesTransactionId)
        repo.setSettlement(deposit, dinner)
        assertEquals(dinner, db.transactionDao().getById(deposit)!!.settlesTransactionId)
        repo.setSettlement(deposit, null)
        assertEquals(null, db.transactionDao().getById(deposit)!!.settlesTransactionId)
    }

    @Test fun changingKinds_dropsLinksThatNoLongerFit() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        val deposit = income(S + 2, 30_000, salary, settles = dinner)
        // The deposit is re-categorized as an expense: it can no longer settle anything.
        repo.updateTransaction(deposit, LocalDate.ofEpochDay(S + 2), 30_000, meal, "")
        assertEquals(null, db.transactionDao().getById(deposit)!!.settlesTransactionId)

        val deposit2 = income(S + 3, 10_000, salary, settles = dinner)
        // The expense becomes income: deposits pointing at it are unlinked.
        repo.updateTransaction(dinner, LocalDate.ofEpochDay(S + 1), 40_000, salary, "")
        assertEquals(null, db.transactionDao().getById(deposit2)!!.settlesTransactionId)
    }

    @Test fun settlementCandidates_areRecentExpensesOnOrBeforeTheDay() = runBlocking {
        val day = S + 20
        val inWindow = expense(day - 14, 1_000)
        val sameDay = expense(day, 2_000)
        expense(day - 15, 3_000)
        expense(day + 1, 4_000)
        income(day - 1, 5_000, salary)
        assertEquals(setOf(inWindow, sameDay), repo.observeSettlementCandidates(day).first().map { it.id }.toSet())
    }

    private companion object {
        val S = LocalDate.of(2026, 9, 23).toEpochDay()
        val E = LocalDate.of(2026, 10, 23).toEpochDay()
        val PERIOD = BudgetPeriod(LocalDate.ofEpochDay(S), LocalDate.ofEpochDay(E))
    }
}
