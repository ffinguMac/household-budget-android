package com.householdbudget.app.domain.recurring

import java.time.LocalDate
import java.time.YearMonth

/** 고정지출 날짜 계산. 그 달에 없는 날(31일 등)은 말일로 당긴다. */
object RecurringSchedule {
    /** 이번 회차 기록 결과. remaining == null 이면 끝 없음, 0 이면 끝남. */
    data class Due(val dates: List<LocalDate>, val next: LocalDate, val remaining: Int?)

    private fun YearMonth.dayOf(dayOfMonth: Int): LocalDate = atDay(minOf(dayOfMonth, lengthOfMonth()))

    /** [from] 당일 또는 그 뒤의 첫 기록일. */
    fun firstDue(dayOfMonth: Int, from: LocalDate): LocalDate {
        val thisMonth = YearMonth.from(from).dayOf(dayOfMonth)
        return if (thisMonth >= from) thisMonth else YearMonth.from(from).plusMonths(1).dayOf(dayOfMonth)
    }

    /** [recorded] 다음 달의 기록일. */
    fun nextAfter(dayOfMonth: Int, recorded: LocalDate): LocalDate = YearMonth.from(recorded).plusMonths(1).dayOf(dayOfMonth)

    /** [today]까지 기록할 날짜들. 앱을 오래 안 열었으면 빠진 달을 모두 채운다. */
    fun due(dayOfMonth: Int, next: LocalDate, remaining: Int?, today: LocalDate): Due {
        val dates = mutableListOf<LocalDate>()
        var n = next
        var left = remaining
        while (n <= today && (left == null || left > 0)) {
            dates += n
            n = nextAfter(dayOfMonth, n)
            left = left?.minus(1)
        }
        return Due(dates, n, left)
    }
}
