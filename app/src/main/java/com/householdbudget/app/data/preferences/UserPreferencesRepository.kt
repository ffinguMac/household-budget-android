package com.householdbudget.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

class UserPreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.dataStore

    val paydayDom: Flow<Int> =
        dataStore.data.map { prefs ->
            prefs[PAYDAY_DOM] ?: DEFAULT_PAYDAY_DOM
        }

    suspend fun setPaydayDom(day: Int) {
        require(day in 1..31)
        dataStore.edit { it[PAYDAY_DOM] = day }
    }

    /** 월급일 변경 시 회계월 아카이브 커서를 초기화한다. */
    suspend fun clearLastSeenPeriodStart() {
        dataStore.edit { it.remove(LAST_SEEN_PERIOD_START) }
    }

    suspend fun getPaydayDomSnapshot(): Int =
        dataStore.data.map { it[PAYDAY_DOM] ?: DEFAULT_PAYDAY_DOM }.first()

    suspend fun getLastSeenPeriodStartSnapshot(): Long? =
        dataStore.data.map { it[LAST_SEEN_PERIOD_START] }.first()

    suspend fun setLastSeenPeriodStart(epochDay: Long) {
        dataStore.edit { it[LAST_SEEN_PERIOD_START] = epochDay }
    }

    /** 월 총 예산 (minor 단위). null = 미설정 (예산 바 숨김). */
    val monthlyBudgetMinor: Flow<Long?> =
        dataStore.data.map { prefs -> prefs[MONTHLY_BUDGET_MINOR] }

    suspend fun setMonthlyBudgetMinor(value: Long?) {
        dataStore.edit { prefs ->
            if (value == null) {
                prefs.remove(MONTHLY_BUDGET_MINOR)
            } else {
                prefs[MONTHLY_BUDGET_MINOR] = value
            }
        }
    }

    val reminderEnabled: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[REMINDER_ENABLED] ?: false }

    val reminderHour: Flow<Int> =
        dataStore.data.map { prefs -> prefs[REMINDER_HOUR] ?: DEFAULT_REMINDER_HOUR }

    suspend fun setReminderEnabled(value: Boolean) {
        dataStore.edit { it[REMINDER_ENABLED] = value }
    }

    suspend fun setReminderHour(value: Int) {
        require(value in 0..23)
        dataStore.edit { it[REMINDER_HOUR] = value }
    }

    val appLockEnabled: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[APP_LOCK_ENABLED] ?: false }

    suspend fun setAppLockEnabled(value: Boolean) {
        dataStore.edit { it[APP_LOCK_ENABLED] = value }
    }

    val darkTheme: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[DARK_THEME] ?: false }

    suspend fun setDarkTheme(value: Boolean) {
        dataStore.edit { it[DARK_THEME] = value }
    }

    /** 예전 가맹점 이름표 정리를 마쳤는지(설치마다 한 번). */
    suspend fun isLegacyLabelCleanupDone(): Boolean = dataStore.data.first()[LEGACY_LABEL_CLEANUP_DONE] ?: false

    suspend fun markLegacyLabelCleanupDone() {
        dataStore.edit { it[LEGACY_LABEL_CLEANUP_DONE] = true }
    }

    /** 자동 기록 상태 판단에 쓰는 시각들. 백업에는 넣지 않는다(기기마다 다르다). */
    data class AutoEntryHealthTimes(
        val connectedAt: Long?,
        val disconnectedAt: Long?,
        val setupAt: Long?,
        val quietDismissedAt: Long?,
        val nudgedAt: Long?,
    )

    suspend fun autoEntryHealthTimes(): AutoEntryHealthTimes = dataStore.data.first().let {
        AutoEntryHealthTimes(it[LISTENER_CONNECTED_AT], it[LISTENER_DISCONNECTED_AT], it[AUTO_SETUP_AT], it[QUIET_DISMISSED_AT], it[HEALTH_NUDGED_AT])
    }

    /** 연결됐다는 것은 알림 접근이 켜졌다는 뜻이라 처음 켠 때도 함께 남긴다. */
    suspend fun markListenerConnected(now: Long) = dataStore.edit {
        it[LISTENER_CONNECTED_AT] = now
        if (it[AUTO_SETUP_AT] == null) it[AUTO_SETUP_AT] = now
    }

    suspend fun markListenerDisconnected(now: Long) = dataStore.edit { it[LISTENER_DISCONNECTED_AT] = now }

    suspend fun markAutoSetupIfAbsent(now: Long) = dataStore.edit { if (it[AUTO_SETUP_AT] == null) it[AUTO_SETUP_AT] = now }

    suspend fun dismissQuiet(now: Long) = dataStore.edit { it[QUIET_DISMISSED_AT] = now }

    suspend fun markHealthNudged(now: Long) = dataStore.edit { it[HEALTH_NUDGED_AT] = now }

    /** 백업 복원: 설정을 한 번에 바꾼다(중간에 멈춰도 섞이지 않게). [lastSeenPeriodStart] null이면 지운다. */
    suspend fun restoreBackupPrefs(
        paydayDom: Int,
        monthlyBudgetMinor: Long?,
        reminderEnabled: Boolean,
        reminderHour: Int,
        darkTheme: Boolean,
        lastSeenPeriodStart: Long?,
    ) {
        require(paydayDom in 1..31 && reminderHour in 0..23)
        dataStore.edit {
            it[PAYDAY_DOM] = paydayDom
            if (monthlyBudgetMinor == null) it.remove(MONTHLY_BUDGET_MINOR) else it[MONTHLY_BUDGET_MINOR] = monthlyBudgetMinor
            it[REMINDER_ENABLED] = reminderEnabled
            it[REMINDER_HOUR] = reminderHour
            it[DARK_THEME] = darkTheme
            if (lastSeenPeriodStart == null) it.remove(LAST_SEEN_PERIOD_START) else it[LAST_SEEN_PERIOD_START] = lastSeenPeriodStart
        }
    }

    companion object {
        private val PAYDAY_DOM = intPreferencesKey("payday_dom")
        private val LAST_SEEN_PERIOD_START = longPreferencesKey("last_seen_period_start_epoch_day")
        private val MONTHLY_BUDGET_MINOR = longPreferencesKey("monthly_budget_minor")
        private val REMINDER_ENABLED = booleanPreferencesKey("reminder_enabled")
        private val REMINDER_HOUR = intPreferencesKey("reminder_hour")
        private val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val DARK_THEME = booleanPreferencesKey("dark_theme")
        private val LEGACY_LABEL_CLEANUP_DONE = booleanPreferencesKey("legacy_label_cleanup_done")
        private val LISTENER_CONNECTED_AT = longPreferencesKey("listener_connected_at_ms")
        private val LISTENER_DISCONNECTED_AT = longPreferencesKey("listener_disconnected_at_ms")
        private val AUTO_SETUP_AT = longPreferencesKey("auto_entry_setup_at_ms")
        private val QUIET_DISMISSED_AT = longPreferencesKey("auto_entry_quiet_dismissed_at_ms")
        private val HEALTH_NUDGED_AT = longPreferencesKey("auto_entry_health_nudged_at_ms")
        private const val DEFAULT_PAYDAY_DOM = 25
        private const val DEFAULT_REMINDER_HOUR = 21
    }
}
