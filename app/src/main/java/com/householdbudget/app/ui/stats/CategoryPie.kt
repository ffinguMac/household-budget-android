package com.householdbudget.app.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.householdbudget.app.R
import com.householdbudget.app.ui.theme.Space
import com.householdbudget.app.ui.theme.categoryStyleOf
import com.householdbudget.app.ui.util.LocalAmountsHidden
import com.householdbudget.app.ui.util.viewedAmount
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 지출 대분류 파이 그래프 + 아래 범례. [rows]는 [buildMapRows] 결과(금액 > 0, 내림차순).
 * 조각이나 범례 줄을 누르면 [onSliceClick](대분류 id).
 */
@Composable
internal fun CategoryPie(
    rows: List<MapRow>,
    onSliceClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val amountsHidden = LocalAmountsHidden.current
    val amounts = remember(rows) { rows.map { it.amountMinor } }
    val colors = rows.map { categoryStyleOf(it.name).color }
    val gap = MaterialTheme.colorScheme.surface
    val descriptions =
        rows.map { row ->
            val amount = viewedAmount(amountsHidden) { compactAmountLabel(row.amountMinor) }
            val pct = row.deltaPercent
            when {
                pct == null -> stringResource(R.string.stats_map_tile_desc_flat, row.name, amount)
                pct > 0 -> stringResource(R.string.stats_map_tile_desc_up, row.name, amount, pct)
                else -> stringResource(R.string.stats_map_tile_desc_down, row.name, amount, -pct)
            }
        }
    val onClick by rememberUpdatedState(onSliceClick)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Canvas(
            modifier =
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(200.dp)
                    .semantics { contentDescription = descriptions.joinToString(", ") }
                    .pointerInput(amounts) {
                        detectTapGestures { p ->
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            if (hypot(p.x - cx, p.y - cy) > minOf(cx, cy)) return@detectTapGestures
                            // atan2 는 3시 방향 0°·시계 방향이라 90°를 더해 12시 기준으로 바꾼다.
                            val deg = (Math.toDegrees(atan2(p.y - cy, p.x - cx).toDouble()).toFloat() + 450f) % 360f
                            pieSliceAt(amounts, deg)?.let { onClick(rows[it].key) }
                        }
                    },
        ) {
            val total = amounts.sum().toFloat()
            var start = -90f
            amounts.forEachIndexed { i, amount ->
                val sweep = amount / total * 360f
                drawArc(colors[i], start, sweep, useCenter = true)
                // 조각 사이 얇은 틈. 한 조각뿐이면 선이 하나 그어져 보이므로 그리지 않는다.
                if (amounts.size > 1) {
                    drawArc(gap, start, sweep, useCenter = true, style = Stroke(width = 2.dp.toPx()))
                }
                start += sweep
            }
        }
        Column {
            rows.forEachIndexed { i, row ->
                PieLegendRow(
                    row = row,
                    color = colors[i],
                    onClick = { onClick(row.key) },
                )
            }
        }
    }
}

@Composable
private fun PieLegendRow(row: MapRow, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(Space.md))
        Text(
            text = "${categoryStyleOf(row.name).emoji} ${row.name}",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${row.sharePercent}%",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(Space.md))
        Text(
            text = row.amountMinor.displayCompactWon(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun Long.displayCompactWon(): String =
    viewedAmount(LocalAmountsHidden.current) { compactAmountLabel(this) }

/** 짧은 금액 라벨: 12,345원 / 1.2만 / 350만 / 1.5억 */
internal fun compactAmountLabel(minor: Long): String =
    when {
        minor >= 100_000_000L ->
            String.format(Locale.KOREA, "%.1f억", minor / 100_000_000.0)
                .replace(".0억", "억")
        minor >= 1_000_000L ->
            String.format(Locale.KOREA, "%.0f만", minor / 10_000.0)
        minor >= 10_000L ->
            String.format(Locale.KOREA, "%.1f만", minor / 10_000.0)
                .replace(".0만", "만")
        else -> String.format(Locale.KOREA, "%,d원", minor)
    }
