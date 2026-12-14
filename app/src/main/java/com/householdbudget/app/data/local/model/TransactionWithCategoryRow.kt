package com.householdbudget.app.data.local.model

/**
 * Room 조회 결과 (거래 + 소분류 + 대분류 정보).
 *
 * @property amountMinor Amount that counts toward totals (>= 0): net of settlements for expenses, 0 for
 *   settlement deposits. Never write it back to the DB — edit and display use [grossAmountMinor].
 * @property kind 거래 종류 — INCOME / EXPENSE / SAVINGS.
 * @property categoryId 거래가 직접 연결된 소분류(leaf) id.
 * @property parentCategoryId 소분류의 대분류 id. 정상 데이터에선 항상 non-null.
 * @property grossAmountMinor The amount actually recorded.
 * @property settledMinor Expense rows: sum of deposits linked to this expense. 0 for other rows.
 * @property settlesTransactionId Income rows: the expense this deposit repays.
 */
data class TransactionWithCategoryRow(
    val id: Long,
    val occurredEpochDay: Long,
    val amountMinor: Long,
    val kind: String,
    val categoryId: Long,
    val categoryName: String,
    val parentCategoryId: Long?,
    val parentCategoryName: String?,
    val memo: String,
    val source: String,
    val grossAmountMinor: Long = amountMinor,
    val settledMinor: Long = 0,
    val settlesTransactionId: Long? = null,
)
