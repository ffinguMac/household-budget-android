package com.householdbudget.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    foreignKeys =
        [
            ForeignKey(
                entity = CategoryEntity::class,
                parentColumns = ["id"],
                childColumns = ["category_id"],
                onDelete = ForeignKey.RESTRICT,
            ),
        ],
    indices =
        [
            Index(value = ["occurred_epoch_day"]),
            Index(value = ["category_id"]),
            Index(value = ["kind"]),
            Index(value = ["settles_transaction_id"]),
        ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "occurred_epoch_day") val occurredEpochDay: Long,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    /** Mirrors the leaf category's kind. Kept in sync by the repository. */
    val kind: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val memo: String = "",
    @ColumnInfo(name = "source", defaultValue = "MANUAL") val source: String = TransactionSource.MANUAL,
    /** INCOME only: the EXPENSE row this deposit repays. No FK; the repository unlinks when that expense goes away. */
    @ColumnInfo(name = "settles_transaction_id") val settlesTransactionId: Long? = null,
)

object TransactionSource {
    const val MANUAL = "MANUAL"
    const val AUTO = "AUTO"
}
