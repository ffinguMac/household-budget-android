package com.householdbudget.app.update

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Play 앱 내 업데이트(유연한 방식). 새 버전이 있으면 Play 안내 창을 띄우고, 뒤에서 다 받으면 [downloaded]가 true.
 * Play 스토어에서 설치한 앱에서만 동작한다. 그 밖(개발 빌드 등)에서는 조회가 실패하고 아무 일도 없다.
 */
class InAppUpdater(private val manager: AppUpdateManager) {
    /** 받은 업데이트가 설치(앱 다시 시작)를 기다리는 중. */
    var downloaded by mutableStateOf(false)
        private set

    private val listener = InstallStateUpdatedListener { state ->
        if (state.installStatus() == InstallStatus.DOWNLOADED) downloaded = true
    }

    /** [ask] false 면 묻지 않고 이미 받은 업데이트만 확인한다(화면 회전 등으로 다시 만들어질 때). */
    fun start(launcher: ActivityResultLauncher<IntentSenderRequest>, ask: Boolean) {
        manager.registerListener(listener)
        manager.appUpdateInfo.addOnSuccessListener { info ->
            when {
                info.installStatus() == InstallStatus.DOWNLOADED -> downloaded = true
                ask && info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) ->
                    manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE))
            }
        }
    }

    /** 앱으로 돌아올 때. 다른 곳에 있는 동안 다 받았으면 안내를 다시 띄운다. */
    fun checkDownloaded() {
        manager.appUpdateInfo.addOnSuccessListener { if (it.installStatus() == InstallStatus.DOWNLOADED) downloaded = true }
    }

    /** 설치하고 앱을 다시 시작한다. */
    fun completeUpdate() {
        manager.completeUpdate()
    }

    fun stop() = manager.unregisterListener(listener)
}
