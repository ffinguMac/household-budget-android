package com.householdbudget.app.autoentry

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.data.repository.IncomingNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class NotificationCaptureService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val repo = (application as? BudgetApplication)?.container?.autoEntryRepository ?: return
        // extras는 타 프로세스가 만든 Bundle이라 읽을 때 예외가 날 수 있다. 메인 스레드 밖에서 runCatching 안에서 읽는다.
        // 내용은 로그에 남기지 않고 실패는 삼킨다.
        scope.launch {
            runCatching {
                val n = sbn.notification
                val extras = n.extras
                repo.handleNotification(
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

    override fun onListenerConnected() {
        val prefs = (application as? BudgetApplication)?.container?.userPreferencesRepository ?: return
        val now = System.currentTimeMillis()
        scope.launch { runCatching { prefs.markListenerConnected(now) } }
    }

    override fun onListenerDisconnected() {
        val prefs = (application as? BudgetApplication)?.container?.userPreferencesRepository ?: return
        val now = System.currentTimeMillis()
        scope.launch { runCatching { prefs.markListenerDisconnected(now) } }
        // 삼성 배터리 관리 등으로 풀린 경우 다시 붙여 달라고 한다. 접근을 끈 경우는 시스템이 무시한다.
        AutoEntryHealthMonitor.requestRebind(this)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
