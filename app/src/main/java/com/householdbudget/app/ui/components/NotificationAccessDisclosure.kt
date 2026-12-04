package com.householdbudget.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.householdbudget.app.BudgetApplication
import com.householdbudget.app.R
import com.householdbudget.app.autoentry.AutoEntryHealthMonitor
import com.householdbudget.app.ui.theme.Space
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * Google Play 사용자 데이터 정책의 "눈에 띄는 공개". 알림 접근 설정 화면을 열기 전에 매번 이 시트를 먼저 보여 준다.
 * 앱 안에서 알림 접근 설정으로 보내는 곳은 모두 이 시트를 거친다(동의해야 설정이 열린다).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationAccessDisclosure(onDismiss: () -> Unit, onAlreadyGranted: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val policyUrl = stringResource(R.string.disclosure_policy_url)
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val prefs = (context.applicationContext as BudgetApplication).container.userPreferencesRepository
    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenHorizontalPadding)
                .padding(bottom = Space.xxxl),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(
                text = stringResource(R.string.disclosure_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            listOf(
                R.string.disclosure_what,
                R.string.disclosure_which,
                R.string.disclosure_why,
                R.string.disclosure_where,
                R.string.disclosure_control,
            ).forEach { res ->
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text("•", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(res),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            TextButton(
                // 브라우저가 없는 기기도 있어 실패는 삼킨다.
                onClick = { runCatching { uriHandler.openUri(policyUrl) } },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.disclosure_policy, policyUrl), style = MaterialTheme.typography.bodySmall)
            }
            if (saveFailed) Text(stringResource(R.string.disclosure_save_failed), color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.disclosure_later))
                }
                Button(
                    onClick = {
                        saving = true
                        saveFailed = false
                        scope.launch {
                            val hadConsent = prefs.hasNotificationConsent()
                            try {
                                prefs.confirmNotificationConsent()
                            } catch (_: IOException) {
                                saveFailed = true
                                saving = false
                                return@launch
                            }
                            onDismiss()
                            if (!hadConsent && AutoEntryHealthMonitor.accessEnabled(context)) onAlreadyGranted()
                            else AutoEntryHealthMonitor.openListenerSettings(context)
                        }
                    },
                    enabled = !saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.disclosure_agree))
                }
            }
        }
    }
}
