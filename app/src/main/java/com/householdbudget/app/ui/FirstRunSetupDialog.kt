package com.householdbudget.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.R
import com.householdbudget.app.ui.components.NotificationAccessDisclosure
import com.householdbudget.app.ui.components.PaydayGrid
import com.householdbudget.app.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * 처음 설치했을 때 한 번: ① 월급날 ② 자동 기록(알림 접근). 밖을 눌러 닫히지 않는다.
 * 알림 접근은 기존 동의 안내([NotificationAccessDisclosure])를 거쳐 시스템 설정으로 간다.
 */
@Composable
fun FirstRunSetupDialog(
    initialPayday: Int,
    onPaydayChosen: (Int) -> Unit,
    onFinish: () -> Unit,
) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    var payday by rememberSaveable { mutableIntStateOf(initialPayday) }
    var showDisclosure by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val prefs = remember(context) { (context.applicationContext as BudgetApplication).container.userPreferencesRepository }
    val scope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.lg),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                Text(
                    text = stringResource(R.string.first_run_step, step),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (step == 1) {
                    Text(
                        text = stringResource(R.string.first_run_payday_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_payday_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PaydayGrid(selected = payday, onSelect = { payday = it })
                    Button(
                        onClick = {
                            onPaydayChosen(payday)
                            step = 2
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.first_run_next)) }
                } else {
                    Text(
                        text = stringResource(R.string.first_run_auto_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.first_run_auto_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showDisclosure = true },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.first_run_auto_allow)) }
                    TextButton(
                        onClick = onFinish,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.first_run_auto_later)) }
                }
            }
        }
    }

    if (showDisclosure) {
        // 동의하면 시스템 알림 접근 설정이 열린다. 거기서 허용했든 아니든 안내는 끝낸다(설정 → 자동 기록에서 다시 켤 수 있다).
        // 동의 안내에서 "나중에"를 누르면 2단계로 돌아온다.
        NotificationAccessDisclosure(
            onDismiss = {
                showDisclosure = false
                scope.launch { if (prefs.hasNotificationConsent()) onFinish() }
            },
            onAlreadyGranted = {},
        )
    }
}
