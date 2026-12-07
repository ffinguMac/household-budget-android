package com.householdbudget.app.update

import android.content.Context
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class InAppUpdaterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fake = FakeAppUpdateManager(context)
    private val updater = InAppUpdater(fake)

    // 가짜 업데이트 관리자는 런처를 쓰지 않는다.
    private val launcher = object : ActivityResultLauncher<IntentSenderRequest>() {
        override fun launch(input: IntentSenderRequest, options: ActivityOptionsCompat?) = Unit
        override fun unregister() = Unit
        override val contract: ActivityResultContract<IntentSenderRequest, *> = ActivityResultContracts.StartIntentSenderForResult()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun updateAvailable_asksThenOffersRestartAfterDownload() {
        fake.setUpdateAvailable(100)
        updater.start(launcher, ask = true); idle()
        assertTrue(fake.isConfirmationDialogVisible)

        fake.userAcceptsUpdate(); fake.downloadStarts(); idle()
        assertFalse(updater.downloaded)
        fake.downloadCompletes(); idle()
        assertTrue(updater.downloaded)

        updater.completeUpdate(); idle()
        assertTrue(fake.isInstallSplashScreenVisible)
    }

    @Test fun noUpdate_doesNotAsk() {
        fake.setUpdateNotAvailable()
        updater.start(launcher, ask = true); idle()
        assertFalse(fake.isConfirmationDialogVisible)
        assertFalse(updater.downloaded)
    }

    @Test fun recreatedScreen_doesNotAskAgain() {
        fake.setUpdateAvailable(100)
        updater.start(launcher, ask = false); idle()
        assertFalse(fake.isConfirmationDialogVisible)
    }
}
