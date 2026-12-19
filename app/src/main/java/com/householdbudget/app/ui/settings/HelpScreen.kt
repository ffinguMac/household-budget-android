package com.householdbudget.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.householdbudget.app.R
import com.householdbudget.app.ui.components.AppTopBar
import com.householdbudget.app.ui.components.ScreenHorizontalPadding
import com.householdbudget.app.ui.theme.Space

/** 사용 방법 화면의 한 토막: 제목과 본문 문구. 문구는 strings_help.xml 에 있다. */
internal data class HelpSection(@StringRes val title: Int, @StringRes val body: Int)

/** 처음 쓰는 순서대로. */
internal val helpSections = listOf(
    HelpSection(R.string.help_start_title, R.string.help_start_body),
    HelpSection(R.string.help_auto_title, R.string.help_auto_body),
    HelpSection(R.string.help_pending_title, R.string.help_pending_body),
    HelpSection(R.string.help_dutch_title, R.string.help_dutch_body),
    HelpSection(R.string.help_add_title, R.string.help_add_body),
    HelpSection(R.string.help_home_title, R.string.help_home_body),
    HelpSection(R.string.help_views_title, R.string.help_views_body),
    HelpSection(R.string.help_budget_title, R.string.help_budget_body),
    HelpSection(R.string.help_backup_title, R.string.help_backup_body),
    HelpSection(R.string.help_trouble_title, R.string.help_trouble_body),
)

@Composable
fun HelpScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        AppTopBar(title = stringResource(R.string.help_title), onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            helpSections.forEach { section ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(
                        text = stringResource(section.title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(section.body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(Space.xxl).navigationBarsPadding())
        }
    }
}
