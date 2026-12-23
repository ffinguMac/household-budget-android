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
class Migration12To13Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test-v13.db"
    private var room: AppDatabase? = null

    @After fun tearDown() {
        room?.close()
        context.deleteDatabase(dbName)
    }

    @Test fun migratesToV13_keepsMerchantRules_withNoMemo() = runBlocking {
        context.deleteDatabase(dbName)
        V6Schema.create(context, dbName).apply {
            AppDatabase.ALL_MIGRATIONS.filter { it.startVersion in 6..11 }.forEach { it.migrate(this) }
            execSQL(
                "INSERT INTO merchant_rules (merchant_key, direction, display_name, category_id, updated_at_ms, ask_every_time) " +
                    "VALUES ('가짜커피', 'OUT', '가짜커피', NULL, 5, 1)",
            )
            version = 12
            close()
        }
        val db =
            Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        room = db
        val rule = db.merchantRuleDao().getByKey("가짜커피", "OUT")!!
        assertNull(rule.memo)
        assertEquals(5L to true, rule.updatedAtMs to rule.askEveryTime)
        db.merchantRuleDao().upsert(rule.copy(memo = "아침 커피"))
        assertEquals("아침 커피", db.merchantRuleDao().getByKey("가짜커피", "OUT")!!.memo)
    }
}
