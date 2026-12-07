package com.householdbudget.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.local.AppDatabase
import com.householdbudget.app.data.local.entity.CategoryEntity
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RecurringExpenseRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: BudgetRepository
    private lateinit var shopping: CategoryEntity
    private var fakeToday = LocalDate.of(2026, 11, 19)

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase.seedCategoriesIfEmpty(db.categoryDao())
        shopping = db.categoryDao().findLeafByPath("EXPENSE", "쇼핑", "온라인쇼핑")!!
        repo = BudgetRepository(
            db, db.transactionDao(), db.categoryDao(), db.archivedPeriodDao(), db.categoryBudgetDao(),
            UserPreferencesRepository(context), todayProvider = { fakeToday },
        )
    }

    @After fun tearDown() = db.close()

    private suspend fun txDays() = db.transactionDao().all().map { LocalDate.ofEpochDay(it.occurredEpochDay) }

    @Test fun installment_recordsEachMonth_catchesUp_andStops() = runBlocking {
        assertEquals(RecurringResult.SAVED, repo.saveRecurringExpense(null, "노트북 할부", 50_000, shopping.id, 25, 3))
        assertEquals(emptyList<LocalDate>(), txDays())

        fakeToday = LocalDate.of(2027, 1, 26) // 두 달 넘게 앱을 안 열었다
        assertEquals(3, repo.recordDueRecurringExpenses())
        assertEquals(listOf(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 25), LocalDate.of(2027, 1, 25)), txDays())
        val tx = db.transactionDao().all().first()
        assertEquals(listOf(50_000L, "EXPENSE", "노트북 할부", "MANUAL"), listOf(tx.amountMinor, tx.kind, tx.memo, tx.source))
        assertEquals(0, db.recurringExpenseDao().all().single().remainingMonths)

        fakeToday = LocalDate.of(2027, 5, 1)
        assertEquals(0, repo.recordDueRecurringExpenses())
        assertEquals(3, txDays().size)
    }

    @Test fun dueToday_isRecordedOnSave_andMatchesNotificationDedupe() = runBlocking {
        repo.saveRecurringExpense(null, "월세", 500_000, shopping.id, 19, null)
        assertEquals(listOf(fakeToday), txDays())
        // 같은 날·같은 금액 알림은 이 거래와 겹쳐 확인 필요(DUP_MANUAL)로 간다.
        assertEquals(1, db.transactionDao().countManualMatch(fakeToday.toEpochDay(), 500_000, "EXPENSE"))
        assertEquals(null, db.recurringExpenseDao().all().single().remainingMonths)
    }

    @Test fun changingDay_afterThisMonthRecorded_doesNotRecordTwice() = runBlocking {
        repo.saveRecurringExpense(null, "구독", 10_000, shopping.id, 19, null) // 11/19 기록, 다음은 12/19
        val id = db.recurringExpenseDao().all().single().id
        repo.saveRecurringExpense(id, "구독", 10_000, shopping.id, 25, null)
        assertEquals(1, txDays().size)
        assertEquals(LocalDate.of(2026, 12, 25), LocalDate.ofEpochDay(db.recurringExpenseDao().all().single().nextEpochDay))
    }

    @Test fun deleting_keepsPastTransactions() = runBlocking {
        repo.saveRecurringExpense(null, "월세", 500_000, shopping.id, 19, null)
        repo.deleteRecurringExpense(db.recurringExpenseDao().all().single().id)
        fakeToday = LocalDate.of(2027, 1, 30)
        repo.recordDueRecurringExpenses()
        assertEquals(1, txDays().size)
    }

    @Test fun rejectsInvalidInput() = runBlocking {
        val income = db.categoryDao().findLeafByPath("INCOME", "수입", "기타")!!
        assertEquals(RecurringResult.INVALID, repo.saveRecurringExpense(null, "x", 1_000, income.id, 5, null))
        assertEquals(RecurringResult.INVALID, repo.saveRecurringExpense(null, " ", 1_000, shopping.id, 5, null))
        assertEquals(RecurringResult.INVALID, repo.saveRecurringExpense(null, "x", 0, shopping.id, 5, null))
        assertEquals(RecurringResult.INVALID, repo.saveRecurringExpense(null, "x", 1_000, shopping.id, 32, null))
        assertEquals(RecurringResult.INVALID, repo.saveRecurringExpense(null, "x", 1_000, shopping.id, 5, 0))
        assertEquals(0, db.recurringExpenseDao().all().size)
    }
}
