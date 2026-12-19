package com.householdbudget.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.toArgb
import com.householdbudget.app.ui.theme.DarkBg
import com.householdbudget.app.ui.theme.LightBg
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.householdbudget.app.ui.theme.Space
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import com.householdbudget.app.update.InAppUpdater
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.householdbudget.app.data.repository.BudgetRepository
import com.householdbudget.app.ui.BudgetNavHost
import com.householdbudget.app.ui.BudgetViewModel
import com.householdbudget.app.ui.BudgetViewModelFactory
import com.householdbudget.app.ui.calendar.CalendarViewModel
import com.householdbudget.app.ui.calendar.CalendarViewModelFactory
import com.householdbudget.app.ui.theme.HouseholdBudgetTheme
import com.householdbudget.app.ui.util.LocalAmountsHidden
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    /** 리마인더 알림으로 열렸으면 true. "확인 필요" 화면으로 옮긴 뒤 false 로 되돌린다(1회성). */
    private val openPending = mutableStateOf(false)

    private val updater by lazy { InAppUpdater(AppUpdateManagerFactory.create(this)) }

    // 결과는 쓰지 않는다. 받기를 거절하면 다음에 앱을 열 때 다시 묻는다.
    private val updateLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            consumeOpenPending(intent)
        } else {
            openPending.value = savedInstanceState.getBoolean(STATE_OPEN_PENDING)
        }
        val app = application as BudgetApplication
        val preferences = app.container.userPreferencesRepository
        // shortcut: 첫 읽기를 막고 기다린다(수 ms). 느려지면 스플래시로 옮긴다
        val systemDarkAtStart =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialDark =
            runBlocking {
                if (preferences.followSystemTheme.first()) systemDarkAtStart else preferences.darkTheme.first()
            }
        applySystemBars(initialDark)
        updater.start(updateLauncher, ask = savedInstanceState == null)
        setContent {
            val followSystem by preferences.followSystemTheme.collectAsStateWithLifecycle(true)
            val chosenDark by preferences.darkTheme.collectAsStateWithLifecycle(initialDark)
            val dark = if (followSystem) isSystemInDarkTheme() else chosenDark
            // 저장된 설정을 읽기 전에는 금액을 먼저 노출하지 않는다.
            val amountsHidden by preferences.amountsHidden.collectAsStateWithLifecycle(initialValue = true)
            LaunchedEffect(dark) { applySystemBars(dark) }
            HouseholdBudgetTheme(dark = dark) {
                CompositionLocalProvider(LocalAmountsHidden provides amountsHidden) {
                    BudgetApp(
                        budgetViewModel =
                            viewModel(
                                factory =
                                    BudgetViewModelFactory(
                                        app.container.budgetRepository,
                                        preferences,
                                    ),
                            ),
                        calendarViewModel =
                            viewModel(
                                factory = CalendarViewModelFactory(app.container.budgetRepository),
                            ),
                        repository = app.container.budgetRepository,
                        openPending = openPending.value,
                        onOpenPendingHandled = { openPending.value = false },
                    )
                    if (updater.downloaded) UpdateReadyBar(onRestart = updater::completeUpdate)
                }
            }
        }
    }

    // 화면에 실제로 적용되는 테마에 맞춰 상태바/내비바 아이콘 색을 정한다.
    private fun applySystemBars(dark: Boolean) {
        val style =
            if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        // 화면 전환 중 두 화면이 반투명해지면 창 배경이 비치므로, 배경도 실제 테마 색으로 맞춘다.
        window.setBackgroundDrawable(ColorDrawable((if (dark) DarkBg else LightBg).toArgb()))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_OPEN_PENDING, openPending.value)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeOpenPending(intent)
    }

    private fun consumeOpenPending(intent: Intent?) {
        // 최근 앱에서 다시 열면 예전 인텐트가 그대로 오므로 무시한다.
        val fromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!fromHistory && intent?.getBooleanExtra(EXTRA_OPEN_PENDING, false) == true) {
            intent.removeExtra(EXTRA_OPEN_PENDING)
            openPending.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        // shortcut: 앱을 켠 채 자정을 넘기면 다음 복귀 때 갱신된다, 자정 틱이 필요해지면 추가
        (application as BudgetApplication).container.budgetRepository.refreshToday()
        updater.checkDownloaded()
    }

    override fun onDestroy() {
        updater.stop()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_PENDING = "open_pending"
        private const val STATE_OPEN_PENDING = "state_open_pending"
    }
}

@Composable
private fun BudgetApp(
    budgetViewModel: BudgetViewModel,
    calendarViewModel: CalendarViewModel,
    repository: BudgetRepository,
    openPending: Boolean,
    onOpenPendingHandled: () -> Unit,
) {
    BudgetNavHost(
        budgetViewModel = budgetViewModel,
        calendarViewModel = calendarViewModel,
        repository = repository,
        openPending = openPending,
        onOpenPendingHandled = onOpenPendingHandled,
    )
}

/** 새 버전을 다 받았을 때 화면 위에 띄우는 줄. [다시 시작]을 누르면 설치하고 앱을 다시 연다. */
@Composable
private fun UpdateReadyBar(onRestart: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(Space.md), contentAlignment = Alignment.TopCenter) {
        Snackbar(
            action = { TextButton(onClick = onRestart) { Text(stringResource(R.string.update_restart)) } },
        ) { Text(stringResource(R.string.update_downloaded)) }
    }
}
