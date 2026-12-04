package com.householdbudget.app.autoentry

import android.app.Notification
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import com.householdbudget.app.data.repository.IncomingNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal suspend inline fun UserPreferencesRepository.withNotificationCapture(
    sourcePackage: String,
    debuggable: Boolean,
    hasListenerAccess: () -> Boolean,
    readAndHandle: () -> Unit,
) {
    if (WatchedApps.isAllowed(sourcePackage, debuggable) && hasNotificationConsent() && hasListenerAccess()) {
        readAndHandle()
    }
}

class NotificationCaptureService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val container = (application as? BudgetApplication)?.container ?: return
        // extras는 타 프로세스가 만든 Bundle이라 읽을 때 예외가 날 수 있다. 메인 스레드 밖에서 runCatching 안에서 읽는다.
        // 내용은 로그에 남기지 않고 실패는 삼킨다.
        scope.launch {
            runCatching {
                container.userPreferencesRepository.withNotificationCapture(
                    sourcePackage = sbn.packageName,
                    debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                    hasListenerAccess = { AutoEntryHealthMonitor.accessEnabled(this@NotificationCaptureService) },
                ) {
                    val n = sbn.notification
                    val extras = n.extras
                    container.autoEntryRepository.handleNotification(
                        IncomingNotification(
                            packageName = sbn.packageName,
                            key = sbn.key,
                            postTimeMs = sbn.postTime,
                            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
                            isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                        ),
                    )
                }
            }
        }
    }

    override fun onListenerConnected() {
        connected = true
    }

    override fun onListenerDisconnected() {
        connected = false
        // 삼성 배터리 관리 등으로 풀린 경우 다시 붙여 달라고 한다. 접근을 끈 경우는 시스템이 무시한다.
        AutoEntryHealthMonitor.requestRebind(this)
    }

    override fun onDestroy() {
        connected = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** 같은 프로세스(manifest에 android:process 없음)의 화면·워커가 읽는다. 프로세스가 죽으면 false로 시작한다. */
        @Volatile var connected = false
            private set
    }
}
