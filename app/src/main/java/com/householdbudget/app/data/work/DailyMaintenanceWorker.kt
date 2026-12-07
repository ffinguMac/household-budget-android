package com.householdbudget.app.data.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.MainActivity
import com.householdbudget.app.R
import com.householdbudget.app.autoentry.AutoEntryHealthMonitor
import com.householdbudget.app.domain.autoentry.AutoEntryHealth
import kotlin.coroutines.cancellation.CancellationException

class DailyMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as? BudgetApplication ?: return Result.failure()
            app.container.budgetRepository.tryArchiveCompletedPeriods()
            app.container.budgetRepository.recordDueRecurringExpenses()
            app.container.autoEntryRepository.purgeOldLogs()
            // 알림 실패로 정리 작업을 다시 돌리지 않는다. 취소는 그대로 올린다.
            try {
                nudgeIfAutoEntryStopped(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    /** 자동 기록이 꺼졌거나(다시 붙여 봐도) 끊겨 있으면 고장 한 번에 한 번, 48시간에 한 번까지 알린다. */
    private suspend fun nudgeIfAutoEntryStopped(app: BudgetApplication) {
        val now = System.currentTimeMillis()
        val health = AutoEntryHealthMonitor.check(app, now).health
        val prefs = app.container.userPreferencesRepository
        val p = prefs.autoEntryHealthPrefs()
        if (!ReminderWorker.canPost(app) || !AutoEntryHealth.shouldNudge(health, p.nudgedThisEpisode, p.nudgedAt, now)) {
            return
        }
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ReminderWorker.createChannel(app, manager)
        val contentIntent = PendingIntent.getActivity(
            app,
            AutoEntryHealthMonitor.NUDGE_NOTIFICATION_ID,
            Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            AutoEntryHealthMonitor.NUDGE_NOTIFICATION_ID,
            NotificationCompat.Builder(app, ReminderWorker.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(app.getString(R.string.auto_health_nudge_title))
                .setContentText(app.getString(R.string.auto_health_nudge_text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build(),
        )
        prefs.markHealthNudged(now)
    }
}
