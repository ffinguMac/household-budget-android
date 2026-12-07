package com.householdbudget.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.local.entity.RecurringExpenseEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Migration9To10Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test-v10.db"
    private var room: AppDatabase? = null

    @After fun tearDown() {
        room?.close()
        context.deleteDatabase(dbName)
    }

    @Test fun migratesToV10_keepsExistingData_andAddsEmptyRecurringTable() = runBlocking {
        context.deleteDatabase(dbName)
        V6Schema.create(context, dbName).apply {
            execSQL("INSERT INTO categories (id, name, kind, parent_id, sort_order) VALUES (1, '식비', 'EXPENSE', NULL, 0)")
            execSQL("INSERT INTO categories (id, name, kind, parent_id, sort_order) VALUES (2, '식사', 'EXPENSE', 1, 0)")
            execSQL("INSERT INTO transactions (occurred_epoch_day, amount_minor, kind, category_id, memo) VALUES (20000, 9000, 'EXPENSE', 2, '점심')")
            close()
        }
        // v6 → … → v10. Room 이 첫 접근 때 v10 스키마(recurring_expenses 포함)와 대조한다.
        val db =
            Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        room = db
        val tx = db.transactionDao().getById(1)!!
        assertEquals(9000L to "점심", tx.amountMinor to tx.memo)
        assertEquals(0, db.recurringExpenseDao().all().size)

        val categoryId = tx.categoryId
        db.recurringExpenseDao().insert(
            RecurringExpenseEntity(name = "할부", amountMinor = 1000, categoryId = categoryId, dayOfMonth = 5, nextEpochDay = 20005, remainingMonths = null),
        )
        assertEquals("할부", db.recurringExpenseDao().all().single().name)
    }
}
