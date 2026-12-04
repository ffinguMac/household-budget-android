package com.householdbudget.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Migration3To4Test {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test-v3.db"

    @After fun tearDown() {
        context.deleteDatabase(dbName)
    }

    @Test fun v3To4PreservesDataAndForeignKeysWithLegacyAlterTable() {
        createV3()
        helper(
            object : SupportSQLiteOpenHelper.Callback(4) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    db.setForeignKeyConstraintsEnabled(false)
                    db.execSQL("PRAGMA legacy_alter_table = ON")
                }

                override fun onCreate(db: SupportSQLiteDatabase) = error("Expected a v3 database")

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    // These settings are connection-local; check them on the connection that runs the migration.
                    assertEquals(listOf(listOf("0")), db.rows("PRAGMA foreign_keys"))
                    assertEquals(listOf(listOf("1")), db.rows("PRAGMA legacy_alter_table"))
                    AppDatabase.ALL_MIGRATIONS.single { it.startVersion == oldVersion && it.endVersion == newVersion }.migrate(db)
                }
            },
        ).use { helper ->
            val db = helper.writableDatabase
            assertCategoryForeignKey(db, "categories", "parent_id", "CASCADE")
            assertCategoryForeignKey(db, "transactions", "category_id", "RESTRICT")
            assertCategoryForeignKey(db, "recurring_rules", "category_id", "RESTRICT")
            assertEquals(emptyList<List<String?>>(), db.rows("PRAGMA foreign_key_check"))
            assertEquals(
                listOf(
                    listOf("4", "식비", "EXPENSE", "10", "기본", "EXPENSE", "0"),
                    listOf("17", "월급", "INCOME", "0", "기본", "INCOME", "0"),
                ),
                db.rows(
                    "SELECT p.id, p.name, p.kind, p.sort_order, c.name, c.kind, c.sort_order " +
                        "FROM categories p JOIN categories c ON c.parent_id = p.id WHERE p.parent_id IS NULL ORDER BY p.id",
                ),
            )
            assertEquals(
                listOf(
                    listOf("22", "20000", "9000", "EXPENSE", "점심", "4", "기본"),
                    listOf("41", "20001", "300000", "INCOME", "11월", "17", "기본"),
                ),
                db.rows(
                    "SELECT t.id, t.occurred_epoch_day, t.amount_minor, t.kind, t.memo, c.parent_id, c.name " +
                        "FROM transactions t JOIN categories c ON c.id = t.category_id ORDER BY t.id",
                ),
            )
            assertEquals(
                listOf(listOf("52", "급여", "25", "300000", "INCOME", "정기", "0", "2025-11", "17", "기본")),
                db.rows(
                    "SELECT r.id, r.name, r.day_of_month, r.amount_minor, r.kind, r.memo, r.enabled, " +
                        "r.last_applied_year_month, c.parent_id, c.name " +
                        "FROM recurring_rules r JOIN categories c ON c.id = r.category_id",
                ),
            )
            assertArchive(db)
        }
    }

    @Test fun v3To9OpensWithRemappedTransactionsAndArchivedTotals() {
        createV3()
        val room = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(
                listOf(
                    listOf("22", "9000", "EXPENSE", "점심", "MANUAL", "식비", "식사"),
                    listOf("41", "300000", "INCOME", "11월", "MANUAL", "수입", "월급"),
                ),
                db.rows(
                    "SELECT t.id, t.amount_minor, t.kind, t.memo, t.source, p.name, c.name " +
                        "FROM transactions t JOIN categories c ON c.id = t.category_id " +
                        "JOIN categories p ON p.id = c.parent_id ORDER BY t.id",
                ),
            )
            assertArchive(db)
            assertEquals(listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM cash_entries"))
        } finally {
            room.close()
        }
    }

    private fun createV3() {
        helper(
            object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    V3_SCHEMA.forEach(db::execSQL)
                    db.execSQL("INSERT INTO categories VALUES (4, '식비', 0, 10), (17, '월급', 1, 0)")
                    db.execSQL("INSERT INTO transactions VALUES (22, 20000, 9000, 0, 4, '점심'), (41, 20001, 300000, 1, 17, '11월')")
                    db.execSQL("INSERT INTO recurring_rules VALUES (52, '급여', 25, 300000, 1, 17, '정기', 0, '2025-11')")
                    db.execSQL("INSERT INTO archived_periods VALUES (63, 19990, 20020, 300000, 9000, 1750000000000)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    error("Only v3 creation is supported")
            },
        ).use { it.writableDatabase }
    }

    private fun helper(callback: SupportSQLiteOpenHelper.Callback): SupportSQLiteOpenHelper =
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(dbName).callback(callback).build(),
        )

    private fun assertCategoryForeignKey(db: SupportSQLiteDatabase, table: String, from: String, onDelete: String) {
        assertEquals(
            listOf(listOf("0", "0", "categories", from, "id", "NO ACTION", onDelete, "NONE")),
            db.rows("PRAGMA foreign_key_list(`$table`)"),
        )
    }

    private fun assertArchive(db: SupportSQLiteDatabase) {
        assertEquals(
            listOf(listOf("63", "19990", "20020", "300000", "9000", "0", "1750000000000")),
            db.rows(
                "SELECT id, start_epoch_day, end_epoch_day, total_income_minor, total_expense_minor, " +
                    "total_savings_minor, archived_at_epoch_ms FROM archived_periods",
            ),
        )
    }

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<String?>> =
        query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(List(cursor.columnCount, cursor::getString))
            }
        }

    private companion object {
        // Room did not export JSON for v3. This is the schema from the historical v3 entities.
        val V3_SCHEMA = listOf(
            """
            CREATE TABLE `categories` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `name` TEXT NOT NULL,
              `is_income` INTEGER NOT NULL,
              `sort_order` INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX `index_categories_sort_order` ON `categories` (`sort_order`)",
            """
            CREATE TABLE `transactions` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `occurred_epoch_day` INTEGER NOT NULL,
              `amount_minor` INTEGER NOT NULL,
              `is_income` INTEGER NOT NULL,
              `category_id` INTEGER NOT NULL,
              `memo` TEXT NOT NULL,
              FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
            """.trimIndent(),
            "CREATE INDEX `index_transactions_occurred_epoch_day` ON `transactions` (`occurred_epoch_day`)",
            "CREATE INDEX `index_transactions_category_id` ON `transactions` (`category_id`)",
            """
            CREATE TABLE `recurring_rules` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `name` TEXT NOT NULL,
              `day_of_month` INTEGER NOT NULL,
              `amount_minor` INTEGER NOT NULL,
              `is_income` INTEGER NOT NULL,
              `category_id` INTEGER NOT NULL,
              `memo` TEXT NOT NULL,
              `enabled` INTEGER NOT NULL,
              `last_applied_year_month` TEXT,
              FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
            """.trimIndent(),
            "CREATE INDEX `index_recurring_rules_category_id` ON `recurring_rules` (`category_id`)",
            """
            CREATE TABLE `archived_periods` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `start_epoch_day` INTEGER NOT NULL,
              `end_epoch_day` INTEGER NOT NULL,
              `total_income_minor` INTEGER NOT NULL,
              `total_expense_minor` INTEGER NOT NULL,
              `archived_at_epoch_ms` INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX `index_archived_periods_start_end` ON `archived_periods` (`start_epoch_day`, `end_epoch_day`)",
            "CREATE INDEX `index_archived_periods_start` ON `archived_periods` (`start_epoch_day`)",
        )
    }
}
