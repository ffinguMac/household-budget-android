package com.householdbudget.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.householdbudget.app.data.repository.BudgetRepository
import com.householdbudget.app.ui.calendar.CalendarViewModel
import com.householdbudget.app.ui.edit.EditTransactionScreen
import java.time.LocalDate

/** 라우트 문자열 정의와 조립을 한곳에 모은다. */
private object BudgetRoutes {
    const val TABS = "tabs"
    const val ARG_DAY = "day"
    const val ADD_PATTERN = "add?$ARG_DAY={$ARG_DAY}"
    const val ARG_TRANSACTION_ID = "transactionId"
    const val EDIT_PATTERN = "edit/{$ARG_TRANSACTION_ID}"

    fun edit(transactionId: Long): String = "edit/$transactionId"

    /** [epochDay] null = 오늘(편집기 기본값). */
    fun add(epochDay: Long?): String = if (epochDay == null) "add" else "add?$ARG_DAY=$epochDay"
}

/** 거래 편집기 진입/이탈 전환 지속시간. */
private const val EDITOR_TRANSITION_MS = 220

@Composable
fun BudgetNavHost(
    budgetViewModel: BudgetViewModel,
    calendarViewModel: CalendarViewModel,
    repository: BudgetRepository,
    openPending: Boolean = false,
    onOpenPendingHandled: () -> Unit = {},
) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    NavHost(navController = navController, startDestination = BudgetRoutes.TABS) {
        composable(
            route = BudgetRoutes.TABS,
            exitTransition = { fadeOut(animationSpec = tween(EDITOR_TRANSITION_MS)) },
            popEnterTransition = { fadeIn(animationSpec = tween(EDITOR_TRANSITION_MS)) },
        ) {
            MainTabScaffold(
                budgetViewModel = budgetViewModel,
                calendarViewModel = calendarViewModel,
                repository = repository,
                onNavigateAdd = { day -> navController.navigate(BudgetRoutes.add(day)) },
                onNavigateEdit = { id -> navController.navigate(BudgetRoutes.edit(id)) },
                // 편집 중에는 요청을 보류하고 사용자가 편집을 끝낸 뒤에만 검토 화면을 연다.
                openPending = openPending && currentEntry?.destination?.route == BudgetRoutes.TABS,
                onOpenPendingHandled = onOpenPendingHandled,
            )
        }
        composable(
            route = BudgetRoutes.ADD_PATTERN,
            arguments =
                listOf(
                    navArgument(BudgetRoutes.ARG_DAY) {
                        type = NavType.LongType
                        defaultValue = Long.MIN_VALUE
                    },
                ),
            enterTransition = {
                slideInVertically(animationSpec = tween(EDITOR_TRANSITION_MS)) { it } +
                    fadeIn(animationSpec = tween(EDITOR_TRANSITION_MS))
            },
            popExitTransition = {
                slideOutVertically(animationSpec = tween(EDITOR_TRANSITION_MS)) { it } +
                    fadeOut(animationSpec = tween(EDITOR_TRANSITION_MS))
            },
        ) { entry ->
            val day = entry.arguments?.getLong(BudgetRoutes.ARG_DAY) ?: Long.MIN_VALUE
            EditTransactionScreen(
                budgetViewModel = budgetViewModel,
                repository = repository,
                transactionId = null,
                onClose = { navController.popBackStack(BudgetRoutes.TABS, inclusive = false) },
                initialDate = if (day == Long.MIN_VALUE) null else LocalDate.ofEpochDay(day),
            )
        }
        composable(
            route = BudgetRoutes.EDIT_PATTERN,
            arguments =
                listOf(
                    navArgument(BudgetRoutes.ARG_TRANSACTION_ID) { type = NavType.LongType },
                ),
            enterTransition = {
                slideInVertically(animationSpec = tween(EDITOR_TRANSITION_MS)) { it } +
                    fadeIn(animationSpec = tween(EDITOR_TRANSITION_MS))
            },
            popExitTransition = {
                slideOutVertically(animationSpec = tween(EDITOR_TRANSITION_MS)) { it } +
                    fadeOut(animationSpec = tween(EDITOR_TRANSITION_MS))
            },
        ) { entry ->
            val transactionId =
                entry.arguments?.getLong(BudgetRoutes.ARG_TRANSACTION_ID) ?: return@composable
            EditTransactionScreen(
                budgetViewModel = budgetViewModel,
                repository = repository,
                transactionId = transactionId,
                onClose = { navController.popBackStack(BudgetRoutes.TABS, inclusive = false) },
            )
        }
    }
}
