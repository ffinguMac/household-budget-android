package com.householdbudget.app.domain.autoentry

import com.householdbudget.app.domain.autoentry.AutoEntryHealth.Companion.DAY_MS
import com.householdbudget.app.domain.autoentry.AutoEntryHealth.Companion.MINUTE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEntryHealthTest {
    private val now = 100 * DAY_MS
    private val longAgo = now - 30 * DAY_MS

    private fun eval(
        access: Boolean = true,
        connected: Long? = longAgo,
        disconnected: Long? = null,
        lastFinance: Long? = now - DAY_MS,
        setup: Long? = longAgo,
        dismissed: Long? = null,
        at: Long = now,
    ) = AutoEntryHealth.evaluate(access, connected, disconnected, lastFinance, setup, dismissed, at)

    @Test fun healthyIsOk() = assertEquals(AutoEntryHealth.OK, eval())

    @Test fun accessOff() = assertEquals(AutoEntryHealth.ACCESS_OFF, eval(access = false))

    @Test fun neverSetUpIsNotNagged() = assertEquals(AutoEntryHealth.OK, eval(access = false, setup = null, lastFinance = null))

    @Test fun disconnectedAfterGrace() =
        assertEquals(AutoEntryHealth.DISCONNECTED, eval(disconnected = now - 5 * MINUTE_MS))

    @Test fun briefDisconnectWithinGraceIsOk() =
        assertEquals(AutoEntryHealth.OK, eval(disconnected = now - 4 * MINUTE_MS))

    @Test fun disconnectedNeverConnectedSinceInstall() =
        assertEquals(AutoEntryHealth.DISCONNECTED, eval(connected = null, disconnected = now - DAY_MS))

    @Test fun reconnectedIsOk() =
        assertEquals(AutoEntryHealth.OK, eval(disconnected = now - DAY_MS, connected = now - DAY_MS + MINUTE_MS))

    @Test fun accessOffWinsOverDisconnected() =
        assertEquals(AutoEntryHealth.ACCESS_OFF, eval(access = false, disconnected = now - DAY_MS))

    @Test fun quietAtFourDays() {
        assertEquals(AutoEntryHealth.QUIET, eval(lastFinance = now - 4 * DAY_MS))
        assertEquals(AutoEntryHealth.OK, eval(lastFinance = now - 4 * DAY_MS + 1))
        assertEquals(AutoEntryHealth.QUIET, eval(lastFinance = null))
    }

    @Test fun newlySetUpIsNotQuiet() {
        assertEquals(AutoEntryHealth.OK, eval(lastFinance = null, setup = now - 3 * DAY_MS))
        assertEquals(AutoEntryHealth.QUIET, eval(lastFinance = null, setup = now - 4 * DAY_MS))
    }

    @Test fun dismissHidesQuietForSevenDays() {
        val dismissedAt = now - 6 * DAY_MS
        assertEquals(AutoEntryHealth.OK, eval(lastFinance = now - 10 * DAY_MS, dismissed = dismissedAt))
        assertEquals(AutoEntryHealth.QUIET, eval(lastFinance = now - 10 * DAY_MS, dismissed = now - 7 * DAY_MS))
    }

    @Test fun newFinanceNotificationEndsDismissal() {
        // 넘긴 뒤 알림이 한 번 왔고, 그 뒤로 다시 4일 조용하면 또 묻는다.
        assertEquals(
            AutoEntryHealth.QUIET,
            eval(lastFinance = now - 4 * DAY_MS, dismissed = now - 5 * DAY_MS),
        )
    }

    @Test fun dismissDoesNotHideRealFailures() =
        assertEquals(AutoEntryHealth.ACCESS_OFF, eval(access = false, dismissed = now))

    @Test fun nudgeOnlyForFailuresAndThrottled() {
        assertTrue(AutoEntryHealth.shouldNudge(AutoEntryHealth.ACCESS_OFF, null, now))
        assertTrue(AutoEntryHealth.shouldNudge(AutoEntryHealth.DISCONNECTED, now - 2 * DAY_MS, now))
        assertFalse(AutoEntryHealth.shouldNudge(AutoEntryHealth.DISCONNECTED, now - 2 * DAY_MS + 1, now))
        assertFalse(AutoEntryHealth.shouldNudge(AutoEntryHealth.QUIET, null, now))
        assertFalse(AutoEntryHealth.shouldNudge(AutoEntryHealth.OK, null, now))
    }
}
