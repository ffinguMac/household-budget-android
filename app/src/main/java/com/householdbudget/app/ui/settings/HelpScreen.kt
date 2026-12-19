package com.householdbudget.app.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.householdbudget.app.R
import com.householdbudget.app.ui.components.AppTopBar
import com.householdbudget.app.ui.components.ScreenHorizontalPadding
import com.householdbudget.app.ui.theme.Space

/** 사용 방법 한 쪽: 제목, 예시 화면 사진(0~2장), 본문. 문구는 strings_help.xml, 사진은 drawable-nodpi/help_*.webp. */
internal data class HelpSection(
    @StringRes val title: Int,
    @StringRes val body: Int,
    @DrawableRes val images: List<Int> = emptyList(),
)

/** 처음 쓰는 순서대로. 한 쪽씩 옆으로 넘겨 본다. */
internal val helpSections = listOf(
    HelpSection(R.string.help_start_title, R.string.help_start_body, listOf(R.drawable.help_payday)),
    HelpSection(R.string.help_auto_title, R.string.help_auto_body, listOf(R.drawable.help_auto)),
    HelpSection(R.string.help_pending_title, R.string.help_pending_body, listOf(R.drawable.help_home_pending, R.drawable.help_triage)),
    HelpSection(R.string.help_dutch_title, R.string.help_dutch_body, listOf(R.drawable.help_dutch)),
    HelpSection(R.string.help_add_title, R.string.help_add_body, listOf(R.drawable.help_add)),
    HelpSection(R.string.help_home_title, R.string.help_home_body, listOf(R.drawable.help_home)),
    HelpSection(R.string.help_views_title, R.string.help_views_body, listOf(R.drawable.help_calendar, R.drawable.help_stats)),
    HelpSection(R.string.help_budget_title, R.string.help_budget_body, listOf(R.drawable.help_budget)),
    HelpSection(R.string.help_backup_title, R.string.help_backup_body, listOf(R.drawable.help_backup)),
    HelpSection(R.string.help_trouble_title, R.string.help_trouble_body, listOf(R.drawable.help_trouble)),
)

@Composable
fun HelpScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { helpSections.size })
    Column(modifier = modifier.fillMaxSize()) {
        AppTopBar(title = stringResource(R.string.help_title), onBack = onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenHorizontalPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.help_swipe_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.help_page_count, pagerState.currentPage + 1, helpSections.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
        ) { page ->
            HelpPage(helpSections[page])
        }
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.CenterHorizontally),
        ) {
            repeat(helpSections.size) { i ->
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (i == pagerState.currentPage) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                )
            }
        }
    }
}

@Composable
private fun HelpPage(section: HelpSection) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenHorizontalPadding, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Text(
            text = stringResource(section.title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (section.images.isNotEmpty()) {
            // 한 장은 가운데에 크게, 두 장은 나란히.
            val fraction = if (section.images.size == 1) 0.62f else 1f
            Row(
                modifier = Modifier.fillMaxWidth(fraction).align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                section.images.forEach { res ->
                    Image(
                        painter = painterResource(res),
                        contentDescription = null, // 사진은 본문과 같은 내용을 보여 주는 예시라 따로 읽어 주지 않는다.
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    )
                }
            }
        }
        Text(
            text = stringResource(section.body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
