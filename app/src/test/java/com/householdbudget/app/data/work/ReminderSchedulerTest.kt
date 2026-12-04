package com.householdbudget.app.data.work

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderSchedulerTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private lateinit var manager: WorkManager

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        manager = WorkManager.getInstance(context)
    }

    @Test fun changingHour_replacesReminderAndSchedulesNewTime() {
        val now = LocalDateTime.now()
        val initialHour = now.plusHours(4).hour
        val changedHour = now.plusHours(7).hour
        ReminderScheduler.schedule(context, initialHour)
        val original = pendingReminder()

        ReminderScheduler.schedule(context, changedHour)
        val updated = pendingReminder()
        assertNotEquals(original.id, updated.id)
        val shift = updated.nextScheduleTimeMillis - original.nextScheduleTimeMillis
        assertTrue("Expected a three-hour shift, got $shift ms", abs(shift - Duration.ofHours(3).toMillis()) < 2_000L)
    }

    @Test fun appRestart_preservesAnAlreadyScheduledReminder() {
        ReminderScheduler.schedule(context, 9)
        val original = pendingReminder()

        ReminderScheduler.schedule(context, 18, replace = false)
        val afterRestart = pendingReminder()
        assertEquals(original.id, afterRestart.id)
        assertEquals(original.nextScheduleTimeMillis, afterRestart.nextScheduleTimeMillis)
    }

    private fun pendingReminder(): WorkInfo = manager.getWorkInfosByTag(ReminderWorker::class.java.name)
        .get(5, TimeUnit.SECONDS).single { it.state == WorkInfo.State.ENQUEUED }
}
