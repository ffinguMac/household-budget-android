package com.householdbudget.app.ui.util

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.householdbudget.app.domain.CategoryKind

internal val LocalAmountsHidden = compositionLocalOf { false }

internal inline fun viewedAmount(hidden: Boolean, format: () -> String): String =
    if (hidden) "••••원" else format()

// 블러는 안드로이드 12(S)+ 에서만 동작한다. 그보다 낮으면 숫자가 그대로 보이므로 ••••원 으로 가린다.
private val BLUR_SUPPORTED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** 가림 상태이고 블러가 되는 기기면 true — 이때 단독 금액은 숫자를 그대로 두고 흐리게 한다. */
@Composable
internal fun isAmountBlurred(): Boolean = LocalAmountsHidden.current && BLUR_SUPPORTED

/** 단독으로 놓인 금액용. 문장 안 금액은 [displayWon] 으로 ••••원 을 쓴다. */
@Composable
internal fun Long.displayWonBlurrable(): String = if (isAmountBlurred()) formatWon() else displayWon()

@Composable
internal fun Long.displaySignedWonBlurrable(kind: CategoryKind): String =
    if (isAmountBlurred()) formatSignedWon(kind) else displaySignedWon(kind)

/** [isAmountBlurred] 일 때만 흐리게 하고, 읽어 주는 화면(접근성)에도 숫자를 내보내지 않는다. */
@Composable
internal fun Modifier.amountBlur(): Modifier =
    if (isAmountBlurred()) blur(8.dp, BlurredEdgeTreatment.Unbounded).clearAndSetSemantics {} else this

@Composable
internal fun Long.displayWon(): String = viewedAmount(LocalAmountsHidden.current) { formatWon() }

@Composable
internal fun Long.displaySignedWon(kind: CategoryKind): String =
    viewedAmount(LocalAmountsHidden.current) { formatSignedWon(kind) }
