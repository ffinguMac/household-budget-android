package com.householdbudget.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.householdbudget.app.R

/** 업데이트 후 한 번: 설정에 사용 방법이 생겼다는 안내. 어느 쪽을 눌러도 다시 뜨지 않는다. */
@Composable
fun HelpIntroDialog(
    onLater: () -> Unit,
    onOpenHelp: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.help_intro_title)) },
        text = { Text(stringResource(R.string.help_intro_body)) },
        confirmButton = { TextButton(onClick = onOpenHelp) { Text(stringResource(R.string.help_intro_open)) } },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.help_intro_later)) } },
    )
}
