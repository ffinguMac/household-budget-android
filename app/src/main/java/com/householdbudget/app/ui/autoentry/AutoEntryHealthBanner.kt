package com.householdbudget.app.ui.autoentry

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.R
import com.householdbudget.app.autoentry.AutoEntryHealthMonitor
import com.householdbudget.app.autoentry.AutoEntryHealthStatus
import com.householdbudget.app.domain.autoentry.AutoEntryHealth
import com.householdbudget.app.ui.components.NotificationAccessDisclosure
import com.householdbudget.app.ui.theme.Space
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 화면이 다시 보일 때마다(시스템 설정에서 돌아올 때 포함) 자동 기록 상태를 새로 읽는다. null = 아직 모름.
 * 상태는 프로세스 전체에 하나라, 탭을 오가거나 목록을 스크롤해도 배너가 깜빡이지 않는다.
 */
@Composable
internal fun rememberAutoEntryHealth(): State<AutoEntryHealthStatus?> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { refresh(context) }
        onPauseOrDispose { job.cancel() }
    }
    return AutoEntryHealthMonitor.status.collectAsStateWithLifecycle()
}

private suspend fun refresh(context: Context) {
    try {
        AutoEntryHealthMonitor.check(context)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // 읽지 못하면 마지막으로 본 상태를 그대로 둔다.
    }
}

/** 다시 붙여 달라고 하고 상태를 다시 읽는다(check가 붙을 틈을 기다린다). */
internal fun reconnect(context: Context, scope: CoroutineScope) {
    scope.launch { refresh(context) }
}

private fun prefsOf(context: Context) = (context.applicationContext as BudgetApplication).container.userPreferencesRepository

/** 홈 맨 위 안내. 문제가 없으면 아무것도 그리지 않는다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoEntryHealthBanner(
    status: AutoEntryHealthStatus?,
    onOpenAutoEntry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDisclosure by remember { mutableStateOf(false) }
    val health = status?.health ?: return
    if (!status.hasNotificationConsent || health == AutoEntryHealth.OK) return

    val (title, desc) = when (health) {
        AutoEntryHealth.ACCESS_OFF -> R.string.auto_health_off_title to R.string.auto_health_off_desc
        AutoEntryHealth.DISCONNECTED -> R.string.auto_health_stopped_title to R.string.auto_health_stopped_desc
        else -> R.string.auto_health_quiet_title to R.string.auto_health_quiet_desc
    }
    // 닫기 버튼: 바로 숨기고 저장한다. 다음에 다시 읽을 때 저장한 값을 따른다.
    fun hideThen(save: suspend () -> Unit) {
        AutoEntryHealthMonitor.markOk()
        scope.launch { runCatching { save() } }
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
            color = if (health.isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = Space.sm),
        )
        Text(
            text = stringResource(desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = Space.sm),
        )
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            when (health) {
                AutoEntryHealth.ACCESS_OFF -> {
                    TextButton(onClick = { hideThen { prefsOf(context).clearAutoSetup() } }) {
                        Text(stringResource(R.string.auto_health_off_opt_out))
                    }
                    TextButton(onClick = { showDisclosure = true }) {
                        Text(stringResource(R.string.auto_health_off_action))
                    }
                }
                AutoEntryHealth.DISCONNECTED -> {
                    TextButton(onClick = { AutoEntryHealthMonitor.openAppDetails(context) }) {
                        Text(stringResource(R.string.auto_health_battery))
                    }
                    TextButton(onClick = { reconnect(context, scope) }) {
                        Text(stringResource(R.string.auto_health_reconnect))
                    }
                }
                else -> {
                    TextButton(onClick = { hideThen { prefsOf(context).dismissQuiet(System.currentTimeMillis()) } }) {
                        Text(stringResource(R.string.auto_health_quiet_dismiss))
                    }
                    TextButton(onClick = onOpenAutoEntry) { Text(stringResource(R.string.auto_health_quiet_check)) }
                }
            }
        }
    }
    if (showDisclosure) NotificationAccessDisclosure(
        onDismiss = { showDisclosure = false },
        onAlreadyGranted = { reconnect(context, scope) },
    )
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
