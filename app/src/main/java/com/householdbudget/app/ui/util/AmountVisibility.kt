package com.householdbudget.app.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.householdbudget.app.domain.CategoryKind

internal val LocalAmountsHidden = compositionLocalOf { false }

internal inline fun viewedAmount(hidden: Boolean, format: () -> String): String =
    if (hidden) "••••원" else format()

@Composable
internal fun Long.displayWon(): String = viewedAmount(LocalAmountsHidden.current) { formatWon() }

@Composable
internal fun Long.displaySignedWon(kind: CategoryKind): String =
    viewedAmount(LocalAmountsHidden.current) { formatSignedWon(kind) }
