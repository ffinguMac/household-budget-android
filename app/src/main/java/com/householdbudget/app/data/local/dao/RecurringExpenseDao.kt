package com.householdbudget.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.householdbudget.app.data.local.entity.RecurringExpenseEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringExpenseDao {
    @Query("SELECT * FROM recurring_expenses ORDER BY id")
    suspend fun all(): List<RecurringExpenseEntity>

    @Query("SELECT * FROM recurring_expenses ORDER BY day_of_month, id")
    fun observeAll(): Flow<List<RecurringExpenseEntity>>

    @Query("SELECT * FROM recurring_expenses WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecurringExpenseEntity?

    @Insert
    suspend fun insert(entity: RecurringExpenseEntity): Long

    @Update
    suspend fun update(entity: RecurringExpenseEntity)

    @Delete
    suspend fun delete(entity: RecurringExpenseEntity)

    @Query("UPDATE recurring_expenses SET category_id = :toId WHERE category_id = :fromId")
    suspend fun repointCategory(fromId: Long, toId: Long)
}
