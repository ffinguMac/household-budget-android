package com.householdbudget.app.ui.autoentry

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.R
import com.householdbudget.app.autoentry.AutoEntryHealthMonitor
import com.householdbudget.app.autoentry.AutoEntryHealthStatus
import com.householdbudget.app.domain.autoentry.AutoEntryHealth
import com.householdbudget.app.ui.theme.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 화면이 다시 보일 때마다(시스템 설정에서 돌아올 때 포함) 자동 기록 상태를 새로 읽는다. null = 아직 모름. */
@Composable
internal fun rememberAutoEntryHealth(): MutableState<AutoEntryHealthStatus?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<AutoEntryHealthStatus?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { state.value = runCatching { AutoEntryHealthMonitor.check(context) }.getOrNull() }
        onPauseOrDispose { job.cancel() }
    }
    return state
}

/** 다시 붙여 달라고 한 뒤 시스템이 연결할 틈을 주고 상태를 다시 읽는다. */
internal fun reconnect(context: Context, scope: CoroutineScope, state: MutableState<AutoEntryHealthStatus?>) {
    AutoEntryHealthMonitor.requestRebind(context)
    scope.launch {
        delay(1_500)
        state.value = runCatching { AutoEntryHealthMonitor.check(context) }.getOrNull()
    }
}

/** 홈 맨 위 안내. 문제가 없으면 아무것도 그리지 않는다. */
@Composable
fun AutoEntryHealthBanner(
    onOpenAutoEntry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberAutoEntryHealth()
    val health = state.value?.health ?: return
    if (health == AutoEntryHealth.OK) return

    val failure = health != AutoEntryHealth.QUIET
    val (title, desc) = when (health) {
        AutoEntryHealth.ACCESS_OFF -> R.string.auto_health_off_title to R.string.auto_health_off_desc
        AutoEntryHealth.DISCONNECTED -> R.string.auto_health_stopped_title to R.string.auto_health_stopped_desc
        else -> R.string.auto_health_quiet_title to R.string.auto_health_quiet_desc
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = Space.md, end = Space.xs, top = Space.md),
    ) {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            color = if (failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = Space.sm),
        )
        Text(
            text = stringResource(desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = Space.sm),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            when (health) {
                AutoEntryHealth.ACCESS_OFF ->
                    TextButton(onClick = { AutoEntryHealthMonitor.openListenerSettings(context) }) {
                        Text(stringResource(R.string.auto_health_off_action))
                    }
                AutoEntryHealth.DISCONNECTED -> {
                    TextButton(onClick = { AutoEntryHealthMonitor.openAppDetails(context) }) {
                        Text(stringResource(R.string.auto_health_battery))
                    }
                    TextButton(onClick = { reconnect(context, scope, state) }) {
                        Text(stringResource(R.string.auto_health_reconnect))
                    }
                }
                else -> {
                    TextButton(onClick = {
                        state.value = null
                        scope.launch {
                            val prefs = (context.applicationContext as BudgetApplication).container.userPreferencesRepository
                            runCatching { prefs.dismissQuiet(System.currentTimeMillis()) }
                        }
                    }) { Text(stringResource(R.string.auto_health_quiet_dismiss)) }
                    TextButton(onClick = onOpenAutoEntry) { Text(stringResource(R.string.auto_health_quiet_check)) }
                }
            }
        }
    }
}

/** "방금" / "5분 전" / "2시간 전" / "3일 전". */
@Composable
internal fun agoLabel(atMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val minutes = ((nowMs - atMs) / AutoEntryHealth.MINUTE_MS).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.auto_health_ago_now)
        minutes < 60 -> stringResource(R.string.auto_health_ago_minutes, minutes.toInt())
        minutes < 24 * 60 -> stringResource(R.string.auto_health_ago_hours, (minutes / 60).toInt())
        else -> stringResource(R.string.auto_health_ago_days, (minutes / (24 * 60)).toInt())
    }
}
