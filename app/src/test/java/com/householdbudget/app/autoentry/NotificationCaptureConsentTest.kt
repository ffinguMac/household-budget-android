package com.householdbudget.app.autoentry

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.householdbudget.app.data.preferences.UserPreferencesRepository
import com.householdbudget.app.domain.autoentry.NotificationParsers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationCaptureConsentTest {
    @Test
    fun notificationContentIsReadOnlyWithCurrentConsentForWatchedPackagesAndOsAccess() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = UserPreferencesRepository(context)
        val financeApp = NotificationParsers.KBANK_PACKAGE
        val reads = mutableListOf<String>()

        suspend fun capture(source: String, hasOsAccess: Boolean = true) {
            UserPreferencesRepository(context).withNotificationCapture(source, false, { hasOsAccess }) {
                reads += source
            }
        }

        // Existing local health/setup state plus an OS grant is not affirmative consent.
        preferences.markAutoSetupIfAbsent(1L)
        capture(financeApp)
        assertEquals(emptyList<String>(), reads)

        preferences.confirmNotificationConsent()
        capture("com.example.chat")
        capture(financeApp, hasOsAccess = false)
        assertEquals(emptyList<String>(), reads)

        capture(financeApp)
        assertEquals(listOf(financeApp), reads)
    }
}
