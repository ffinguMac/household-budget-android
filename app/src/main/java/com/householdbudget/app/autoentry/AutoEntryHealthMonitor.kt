package com.householdbudget.app.autoentry

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.domain.autoentry.AutoEntryHealth

data class AutoEntryHealthStatus(val health: AutoEntryHealth, val lastFinanceNotificationAt: Long?)

/** 화면·워커가 같은 방식으로 자동 기록 상태를 읽는다. */
object AutoEntryHealthMonitor {
    fun accessEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    suspend fun check(context: Context, now: Long = System.currentTimeMillis()): AutoEntryHealthStatus {
        val container = (context.applicationContext as BudgetApplication).container
        val prefs = container.userPreferencesRepository
        val access = accessEnabled(context)
        if (access) prefs.markAutoSetupIfAbsent(now)
        val t = prefs.autoEntryHealthTimes()
        val last = container.autoEntryRepository.lastFinanceNotificationAt()
        return AutoEntryHealthStatus(
            AutoEntryHealth.evaluate(access, t.connectedAt, t.disconnectedAt, last, t.setupAt, t.quietDismissedAt, now),
            last,
        )
    }

    /** 끊긴 알림 읽기를 시스템에 다시 붙여 달라고 한다. 접근이 꺼져 있으면 시스템이 거절하므로 실패는 삼킨다. */
    fun requestRebind(context: Context) {
        runCatching {
            NotificationListenerService.requestRebind(ComponentName(context, NotificationCaptureService::class.java))
        }
    }

    fun openListenerSettings(context: Context) {
        // 일부 기기에는 알림 접근 설정 화면이 없어서 앱 정보 화면으로 대신 연다.
        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { openAppDetails(context) }
    }

    /** 배터리 사용(제한 없음)은 앱 정보 화면에서 바꾼다. 새 권한이 필요한 화면은 쓰지 않는다. */
    fun openAppDetails(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
}
