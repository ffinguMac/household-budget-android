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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AutoEntryHealthStatus(
    val health: AutoEntryHealth,
    val lastFinanceNotificationAt: Long?,
    val hasNotificationConsent: Boolean,
)

/** 화면·워커가 같은 방식으로 자동 기록 상태를 읽는다. */
object AutoEntryHealthMonitor {
    const val NUDGE_NOTIFICATION_ID = 1002
    private const val REBIND_WAIT_MS = 1_500L

    // 프로세스 전체에서 마지막으로 본 상태. 탭을 오가도 배너가 사라졌다 나타나지 않게 한다. null = 아직 모름.
    private val _status = MutableStateFlow<AutoEntryHealthStatus?>(null)
    val status: StateFlow<AutoEntryHealthStatus?> = _status.asStateFlow()

    fun accessEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** 끊겨 보이면 한 번 다시 붙여 달라고 하고 잠깐 기다린 뒤에 판단한다. 결과는 [status]에도 남긴다. */
    suspend fun check(context: Context, now: Long = System.currentTimeMillis()): AutoEntryHealthStatus {
        val container = (context.applicationContext as BudgetApplication).container
        val prefs = container.userPreferencesRepository
        val hasConsent = prefs.hasNotificationConsent()
        val access = hasConsent && accessEnabled(context)
        var p = prefs.autoEntryHealthPrefs()
        if (access && p.setupAt == null) {
            prefs.markAutoSetupIfAbsent(now)
            p = prefs.autoEntryHealthPrefs()
        }
        if (access && !NotificationCaptureService.connected) {
            requestRebind(context)
            delay(REBIND_WAIT_MS)
        }
        val last = if (hasConsent) container.autoEntryRepository.lastFinanceNotificationAt() else null
        val health = if (!hasConsent) AutoEntryHealth.OK else AutoEntryHealth.evaluate(
            access && accessEnabled(context), NotificationCaptureService.connected, last, p.setupAt, p.quietDismissedAt, now,
        )
        if (!health.isFailure) {
            // 고쳐졌으면 "멈춘 것 같아요" 알림을 거두고 다음 고장 때 다시 알릴 수 있게 한다.
            NotificationManagerCompat.from(context).cancel(NUDGE_NOTIFICATION_ID)
            if (p.nudgedThisEpisode) prefs.endHealthEpisode()
        }
        return AutoEntryHealthStatus(health, last, hasConsent).also { _status.value = it }
    }

    /** 사용자가 배너를 닫았을 때 다시 읽기 전까지 바로 숨긴다. */
    fun markOk() {
        _status.value = _status.value?.copy(health = AutoEntryHealth.OK)
    }

    /** 끊긴 알림 읽기를 시스템에 다시 붙여 달라고 한다. 접근이 꺼져 있으면 시스템이 거절하므로 실패는 삼킨다. */
    fun requestRebind(context: Context) {
        runCatching {
            NotificationListenerService.requestRebind(ComponentName(context, NotificationCaptureService::class.java))
        }
    }

    /** Play 정책상 NotificationAccessDisclosure(동의 시트)에서만 부른다. 화면에서 바로 부르지 않는다. */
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
