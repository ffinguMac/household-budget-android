package com.householdbudget.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.householdbudget.app.data.local.entity.TransactionEntity
import com.householdbudget.app.data.local.model.CategoryLastUsedRow
import com.householdbudget.app.data.local.model.DayTotalRow
import com.householdbudget.app.data.local.model.PeriodAggregateRow
import com.householdbudget.app.data.local.model.TransactionWithCategoryRow
import kotlinx.coroutines.flow.Flow

/** Sum of INCOME deposits linked to transaction `t` (its settlements). Needs `t` in scope. */
internal const val SETTLED_SQL =
    "(SELECT COALESCE(SUM(s.amount_minor), 0) FROM transactions s WHERE s.settles_transaction_id = t.id AND s.kind = 'INCOME')"

// shortcut: matches category by name "정산금", upgrade to a category flag if users rename it
/**
 * The single definition of what a transaction `t` (leaf category `c`) adds to totals:
 * linked deposits and "정산금" deposits add 0 to income; an expense adds max(0, amount − settlements).
 */
internal const val COUNTED_AMOUNT_SQL =
    "(CASE WHEN t.kind = 'INCOME' AND (t.settles_transaction_id IS NOT NULL OR TRIM(c.name) = '정산금') THEN 0 " +
        "WHEN t.kind = 'EXPENSE' THEN MAX(0, t.amount_minor - $SETTLED_SQL) " +
        "ELSE t.amount_minor END)"

private const val ROW_COLUMNS =
    """
    t.id AS id,
    t.occurred_epoch_day AS occurredEpochDay,
    $COUNTED_AMOUNT_SQL AS amountMinor,
    t.kind AS kind,
    t.category_id AS categoryId,
    c.name AS categoryName,
    c.parent_id AS parentCategoryId,
    p.name AS parentCategoryName,
    t.memo AS memo,
    t.source AS source,
    t.amount_minor AS grossAmountMinor,
    CASE WHEN t.kind = 'EXPENSE' THEN $SETTLED_SQL ELSE 0 END AS settledMinor,
    t.settles_transaction_id AS settlesTransactionId
    """

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY id")
    suspend fun all(): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity)

    @Delete
    suspend fun delete(entity: TransactionEntity)

    @Query("SELECT COUNT(*) FROM transactions WHERE source = 'MANUAL' AND occurred_epoch_day = :epochDay AND amount_minor = :amountMinor AND kind = :kind")
    suspend fun countManualMatch(epochDay: Long, amountMinor: Long, kind: String): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE occurred_epoch_day >= :startEx AND occurred_epoch_day < :endEx")
    suspend fun countBetween(startEx: Long, endEx: Long): Int

    @Query("DELETE FROM transactions WHERE occurred_epoch_day >= :startEx AND occurred_epoch_day < :endEx")
    suspend fun deleteBetween(startEx: Long, endEx: Long): Int

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query(
        """
        SELECT $ROW_COLUMNS
        FROM transactions t
        INNER JOIN categories c ON c.id = t.category_id
        LEFT JOIN categories p ON p.id = c.parent_id
        WHERE t.occurred_epoch_day >= :startEx
          AND t.occurred_epoch_day < :endEx
        ORDER BY t.occurred_epoch_day DESC, t.id DESC
        """,
    )
    fun observeBetween(startEx: Long, endEx: Long): Flow<List<TransactionWithCategoryRow>>

    @Query(
        """
        SELECT $ROW_COLUMNS
        FROM transactions t
        INNER JOIN categories c ON c.id = t.category_id
        LEFT JOIN categories p ON p.id = c.parent_id
        WHERE t.id = :id
        LIMIT 1
        """,
    )
    suspend fun getWithCategoryById(id: Long): TransactionWithCategoryRow?

    @Query(
        """
        SELECT t.occurred_epoch_day AS dayEpoch,
               COALESCE(SUM(CASE WHEN t.kind = 'INCOME' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS incomeMinor,
               COALESCE(SUM(CASE WHEN t.kind = 'EXPENSE' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS expenseMinor,
               COALESCE(SUM(CASE WHEN t.kind = 'SAVINGS' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS savingsMinor
        FROM transactions t
        INNER JOIN categories c ON c.id = t.category_id
        WHERE t.occurred_epoch_day >= :minEx AND t.occurred_epoch_day <= :maxEx
        GROUP BY t.occurred_epoch_day
        """,
    )
    fun observeDayTotalsBetween(minEx: Long, maxEx: Long): Flow<List<DayTotalRow>>

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN t.kind = 'INCOME' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS incomeMinor,
            COALESCE(SUM(CASE WHEN t.kind = 'EXPENSE' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS expenseMinor,
            COALESCE(SUM(CASE WHEN t.kind = 'SAVINGS' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS savingsMinor
        FROM transactions t
        INNER JOIN categories c ON c.id = t.category_id
        WHERE t.occurred_epoch_day >= :startEx AND t.occurred_epoch_day < :endEx
        """,
    )
    suspend fun aggregateBetween(startEx: Long, endEx: Long): PeriodAggregateRow

    /** Unlinks deposits that point at [expenseId] (it was deleted or is no longer an expense). */
    @Query("UPDATE transactions SET settles_transaction_id = NULL WHERE settles_transaction_id = :expenseId")
    suspend fun unlinkSettlementsOf(expenseId: Long): Int

    /** Unlinks deposits whose expense no longer exists (bulk deletes). */
    @Query(
        "UPDATE transactions SET settles_transaction_id = NULL " +
            "WHERE settles_transaction_id IS NOT NULL AND settles_transaction_id NOT IN (SELECT id FROM transactions)",
    )
    suspend fun unlinkDanglingSettlements(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE category_id = :categoryId")
    suspend fun countByCategory(categoryId: Long): Int

    @Query("UPDATE transactions SET category_id = :toId WHERE category_id = :fromId")
    suspend fun moveCategory(fromId: Long, toId: Long): Int

    @Query("SELECT category_id AS categoryId, MAX(occurred_epoch_day) AS lastEpochDay FROM transactions GROUP BY category_id")
    fun observeLastUsedByCategory(): Flow<List<CategoryLastUsedRow>>
}
