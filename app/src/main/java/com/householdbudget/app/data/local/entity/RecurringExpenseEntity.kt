package com.householdbudget.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 고정지출(할부·월세·구독). 매달 [dayOfMonth]일에 거래를 만든다(그 달에 없는 날은 말일).
 * [nextEpochDay] = 아직 기록하지 않은 다음 기록일. [remainingMonths] null = 끝 없음, 0 = 끝남.
 */
@Entity(
    tableName = "recurring_expenses",
    foreignKeys =
        [
            ForeignKey(
                entity = CategoryEntity::class,
                parentColumns = ["id"],
                childColumns = ["category_id"],
                onDelete = ForeignKey.RESTRICT,
            ),
        ],
    indices = [Index(value = ["category_id"])],
)
data class RecurringExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "day_of_month") val dayOfMonth: Int,
    @ColumnInfo(name = "next_epoch_day") val nextEpochDay: Long,
    @ColumnInfo(name = "remaining_months") val remainingMonths: Int?,
)
