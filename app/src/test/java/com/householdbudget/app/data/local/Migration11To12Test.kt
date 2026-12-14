package com.householdbudget.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Migration11To12Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test-v12.db"
    private var room: AppDatabase? = null

    @After fun tearDown() {
        room?.close()
        context.deleteDatabase(dbName)
    }

    @Test fun migratesToV12_keepsTransactions_withNoSettlementLink() = runBlocking {
        context.deleteDatabase(dbName)
        V6Schema.create(context, dbName).apply {
            execSQL("INSERT INTO categories (id, name, kind, parent_id, sort_order) VALUES (1, '식비', 'EXPENSE', NULL, 0)")
            execSQL("INSERT INTO categories (id, name, kind, parent_id, sort_order) VALUES (2, '식사', 'EXPENSE', 1, 0)")
            execSQL("INSERT INTO transactions (occurred_epoch_day, amount_minor, kind, category_id, memo) VALUES (20000, 40000, 'EXPENSE', 2, '회식')")
            close()
        }
        // v6 → … → v12. Room validates the v12 schema (new column + index) on first access.
        val db =
            Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        room = db
        val tx = db.transactionDao().getById(1)!!
        assertEquals(40000L to "회식", tx.amountMinor to tx.memo)
        assertNull(tx.settlesTransactionId)
        assertEquals(40000L, db.transactionDao().aggregateBetween(20000, 20001).expenseMinor)
    }
}
