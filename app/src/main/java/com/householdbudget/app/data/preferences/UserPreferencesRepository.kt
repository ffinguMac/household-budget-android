package com.householdbudget.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

private val notificationConsentVersion = intPreferencesKey("consent_version")
private const val CURRENT_NOTIFICATION_CONSENT_VERSION = 1
private var consentStore: DataStore<Preferences>? = null

@Synchronized
private fun notificationConsentStore(context: Context): DataStore<Preferences> =
    consentStore ?: PreferenceDataStoreFactory.create {
        File(context.noBackupFilesDir, "notification_consent.preferences_pb")
    }.also { consentStore = it }

class UserPreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.dataStore
    private val consentStore = notificationConsentStore(context.applicationContext)

    internal suspend fun hasNotificationConsent(): Boolean = consentStore.data
        .map { it[notificationConsentVersion] == CURRENT_NOTIFICATION_CONSENT_VERSION }
        .catch { if (it is IOException) emit(false) else throw it }
        .first()

    internal suspend fun confirmNotificationConsent() {
        consentStore.edit { it[notificationConsentVersion] = CURRENT_NOTIFICATION_CONSENT_VERSION }
    }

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

    val amountsHidden: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[AMOUNTS_HIDDEN] ?: false }

    suspend fun setAmountsHidden(value: Boolean) {
        dataStore.edit { it[AMOUNTS_HIDDEN] = value }
    }

    val darkTheme: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[DARK_THEME] ?: false }

    /** 라이트/다크를 직접 고르면 휴대폰 설정 따라가기는 꺼진다. */
    suspend fun setDarkTheme(value: Boolean) {
        dataStore.edit {
            it[DARK_THEME] = value
            it[FOLLOW_SYSTEM_THEME] = false
        }
    }

    /** 기본값은 휴대폰 설정 따라가기. 예전에 테마를 직접 고른 사용자는 그 선택을 유지한다. */
    val followSystemTheme: Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[FOLLOW_SYSTEM_THEME] ?: (prefs[DARK_THEME] == null) }

    suspend fun setFollowSystemTheme() {
        dataStore.edit { it[FOLLOW_SYSTEM_THEME] = true }
    }

    /** 예전 가맹점 이름표 정리를 마쳤는지(설치마다 한 번). */
    suspend fun isFirstRunSetupDone(): Boolean = dataStore.data.first()[FIRST_RUN_SETUP_DONE] ?: false

    suspend fun setFirstRunSetupDone(done: Boolean) {
        dataStore.edit { it[FIRST_RUN_SETUP_DONE] = done }
    }

    /** 업데이트 후 "사용 방법이 생겼어요" 안내를 이미 봤는지(없으면 아직 안 본 것). */
    suspend fun isHelpIntroSeen(): Boolean = dataStore.data.first()[HELP_INTRO_SEEN] ?: false

    suspend fun setHelpIntroSeen(seen: Boolean) {
        dataStore.edit { it[HELP_INTRO_SEEN] = seen }
    }

    suspend fun isLegacyLabelCleanupDone(): Boolean = dataStore.data.first()[LEGACY_LABEL_CLEANUP_DONE] ?: false

    suspend fun markLegacyLabelCleanupDone() {
        dataStore.edit { it[LEGACY_LABEL_CLEANUP_DONE] = true }
    }

    /** 자동 기록 상태 판단에 쓰는 값들. 앱 안 백업에는 넣지 않는다(시스템 백업으로는 새 기기에 따라갈 수 있다). */
    data class AutoEntryHealthPrefs(
        val setupAt: Long?,
        val quietDismissedAt: Long?,
        val nudgedAt: Long?,
        val nudgedThisEpisode: Boolean,
    )

    suspend fun autoEntryHealthPrefs(): AutoEntryHealthPrefs = dataStore.data.first().let {
        AutoEntryHealthPrefs(it[AUTO_SETUP_AT], it[QUIET_DISMISSED_AT], it[HEALTH_NUDGED_AT], it[HEALTH_NUDGED_EPISODE] ?: false)
    }

    suspend fun markAutoSetupIfAbsent(now: Long) {
        dataStore.edit { if (it[AUTO_SETUP_AT] == null) it[AUTO_SETUP_AT] = now }
    }

    /** "쓰지 않을게요": 알림 접근이 다시 켜질 때까지 꺼짐·조용함을 알리지 않는다. */
    suspend fun clearAutoSetup() {
        dataStore.edit { it.remove(AUTO_SETUP_AT) }
    }

    suspend fun dismissQuiet(now: Long) {
        dataStore.edit { it[QUIET_DISMISSED_AT] = now }
    }

    suspend fun markHealthNudged(now: Long) {
        dataStore.edit {
            it[HEALTH_NUDGED_AT] = now
            it[HEALTH_NUDGED_EPISODE] = true
        }
    }

    /** 고장이 풀렸다: 다음 고장 때 다시 한 번 알릴 수 있다. */
    suspend fun endHealthEpisode() {
        dataStore.edit { it.remove(HEALTH_NUDGED_EPISODE) }
    }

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
            it[FOLLOW_SYSTEM_THEME] = false
            if (lastSeenPeriodStart == null) it.remove(LAST_SEEN_PERIOD_START) else it[LAST_SEEN_PERIOD_START] = lastSeenPeriodStart
        }
    }

    companion object {
        private val PAYDAY_DOM = intPreferencesKey("payday_dom")
        private val LAST_SEEN_PERIOD_START = longPreferencesKey("last_seen_period_start_epoch_day")
        private val MONTHLY_BUDGET_MINOR = longPreferencesKey("monthly_budget_minor")
        private val REMINDER_ENABLED = booleanPreferencesKey("reminder_enabled")
        private val REMINDER_HOUR = intPreferencesKey("reminder_hour")
        private val AMOUNTS_HIDDEN = booleanPreferencesKey("amounts_hidden")
        private val DARK_THEME = booleanPreferencesKey("dark_theme")
        private val FOLLOW_SYSTEM_THEME = booleanPreferencesKey("follow_system_theme")
        private val LEGACY_LABEL_CLEANUP_DONE = booleanPreferencesKey("legacy_label_cleanup_done")
        private val FIRST_RUN_SETUP_DONE = booleanPreferencesKey("first_run_setup_done")
        private val HELP_INTRO_SEEN = booleanPreferencesKey("help_intro_seen")
        private val AUTO_SETUP_AT = longPreferencesKey("auto_entry_setup_at_ms")
        private val QUIET_DISMISSED_AT = longPreferencesKey("auto_entry_quiet_dismissed_at_ms")
        private val HEALTH_NUDGED_AT = longPreferencesKey("auto_entry_health_nudged_at_ms")
        private val HEALTH_NUDGED_EPISODE = booleanPreferencesKey("auto_entry_health_nudged_episode")
        private const val DEFAULT_PAYDAY_DOM = 25
        private const val DEFAULT_REMINDER_HOUR = 21
    }
}
