package com.householdbudget.app.domain.recurring

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class RecurringScheduleTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test fun firstDue_laterThisMonth_isThisMonth() = assertEquals(d(2026, 12, 25), RecurringSchedule.firstDue(25, d(2026, 12, 7)))
    @Test fun firstDue_today_isToday() = assertEquals(d(2026, 12, 7), RecurringSchedule.firstDue(7, d(2026, 12, 7)))
    @Test fun firstDue_alreadyPassed_isNextMonth() = assertEquals(d(2027, 1, 5), RecurringSchedule.firstDue(5, d(2026, 12, 7)))
    @Test fun firstDue_31_inShortMonth_isLastDay() = assertEquals(d(2027, 2, 28), RecurringSchedule.firstDue(31, d(2027, 2, 1)))

    @Test fun nextAfter_keepsDayAcrossShortMonth() {
        assertEquals(d(2027, 2, 28), RecurringSchedule.nextAfter(31, d(2027, 1, 31)))
        assertEquals(d(2027, 3, 31), RecurringSchedule.nextAfter(31, d(2027, 2, 28)))
    }

    @Test fun due_catchesUpMissedMonths_andStopsAtToday() {
        val r = RecurringSchedule.due(dayOfMonth = 25, next = d(2026, 10, 25), remaining = null, today = d(2026, 12, 7))
        assertEquals(listOf(d(2026, 10, 25), d(2026, 11, 25)), r.dates)
        assertEquals(d(2026, 12, 25), r.next)
        assertEquals(null, r.remaining)
    }

    @Test fun due_stopsWhenMonthsRunOut() {
        val r = RecurringSchedule.due(dayOfMonth = 1, next = d(2026, 10, 1), remaining = 2, today = d(2026, 12, 7))
        assertEquals(listOf(d(2026, 10, 1), d(2026, 11, 1)), r.dates)
        assertEquals(0, r.remaining)
    }

    @Test fun due_nothingYet() {
        val r = RecurringSchedule.due(dayOfMonth = 25, next = d(2026, 12, 25), remaining = 3, today = d(2026, 12, 7))
        assertEquals(emptyList<LocalDate>(), r.dates)
        assertEquals(d(2026, 12, 25), r.next)
        assertEquals(3, r.remaining)
    }
}
