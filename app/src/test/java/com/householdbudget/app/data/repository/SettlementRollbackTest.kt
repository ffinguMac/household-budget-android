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

/** 정산 연결·정산금 분류는 합계에 영향을 주지 않는다(되돌림): 입금은 수입에, 지출은 기록한 금액 그대로 합산한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SettlementRollbackTest {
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

    @Test fun settlementCategoryDeposit_countsAsIncome() = runBlocking {
        expense(S + 1, 40_000)
        income(S + 2, 30_000, settlement)
        assertEquals(everywhere(30_000, 40_000), totals())
    }

    @Test fun linkedDeposit_countsAsIncome_andDoesNotShrinkTheExpense() = runBlocking {
        val dinner = expense(S + 1, 40_000)
        income(S + 2, 30_000, salary, settles = dinner)
        assertEquals(everywhere(30_000, 40_000), totals())
    }

    private companion object {
        val S = LocalDate.of(2026, 9, 23).toEpochDay()
        val E = LocalDate.of(2026, 10, 23).toEpochDay()
        val PERIOD = BudgetPeriod(LocalDate.ofEpochDay(S), LocalDate.ofEpochDay(E))
    }
}
