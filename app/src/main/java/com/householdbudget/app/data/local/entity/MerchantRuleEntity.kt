package com.householdbudget.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(tableName = "merchant_rules", primaryKeys = ["merchant_key", "direction"])
data class MerchantRuleEntity(
    @ColumnInfo(name = "merchant_key") val merchantKey: String,
    /** Direction.name */
    val direction: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    /** null = 기록 안 함 */
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
    /** true = 자동 기록하지 않고 매번 확인 필요로 보낸다. categoryId는 추천으로만 쓴다. */
    @ColumnInfo(name = "ask_every_time", defaultValue = "0") val askEveryTime: Boolean = false,
    /** 자동 기록 거래에 쓸 메모. null = 가맹점 이름. */
    val memo: String? = null,
)
