package com.householdbudget.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.householdbudget.app.data.local.entity.ArchivedPeriodEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ArchivedPeriodDao {
    @Query("SELECT * FROM archived_periods ORDER BY id")
    suspend fun all(): List<ArchivedPeriodEntity>

    @Query(
        """
        SELECT COUNT(*) FROM archived_periods
        WHERE start_epoch_day = :startEx AND end_epoch_day = :endEx
        """,
    )
    suspend fun countByBounds(startEx: Long, endEx: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ArchivedPeriodEntity): Long

    /** 합계 칼럼은 저장된 스냅샷 대신 지금 거래로 계산한다(지난 거래를 고쳐도 따라온다). */
    @Query(
        """
        SELECT a.id, a.start_epoch_day, a.end_epoch_day, a.archived_at_epoch_ms,
               COALESCE(SUM(CASE WHEN t.kind = 'INCOME'  THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS total_income_minor,
               COALESCE(SUM(CASE WHEN t.kind = 'EXPENSE' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS total_expense_minor,
               COALESCE(SUM(CASE WHEN t.kind = 'SAVINGS' THEN $COUNTED_AMOUNT_SQL ELSE 0 END), 0) AS total_savings_minor
        FROM archived_periods a
        LEFT JOIN transactions t
               ON t.occurred_epoch_day >= a.start_epoch_day AND t.occurred_epoch_day < a.end_epoch_day
        LEFT JOIN categories c ON c.id = t.category_id
        GROUP BY a.id ORDER BY a.start_epoch_day DESC
        """,
    )
    fun observeAll(): Flow<List<ArchivedPeriodEntity>>

    @Query("DELETE FROM archived_periods WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("SELECT * FROM archived_periods WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ArchivedPeriodEntity?
}
