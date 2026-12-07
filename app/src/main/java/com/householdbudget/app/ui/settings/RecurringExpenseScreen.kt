package com.householdbudget.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.householdbudget.app.R
import com.householdbudget.app.data.local.entity.RecurringExpenseEntity
import com.householdbudget.app.data.repository.BudgetRepository
import com.householdbudget.app.data.repository.MAX_RECURRING_MONTHS
import com.householdbudget.app.data.repository.MAX_RECURRING_NAME
import com.householdbudget.app.data.repository.RecurringResult
import com.householdbudget.app.domain.CategoryKind
import com.householdbudget.app.ui.BudgetViewModel
import com.householdbudget.app.ui.components.AppTopBar
import com.householdbudget.app.ui.components.CategoryPicker
import com.householdbudget.app.ui.components.CustomCategoryDialogs
import com.householdbudget.app.ui.components.CustomCategoryRequest
import com.householdbudget.app.ui.components.EmptyState
import com.householdbudget.app.ui.components.ScreenHorizontalPadding
import com.householdbudget.app.ui.components.cardBorder
import com.householdbudget.app.ui.theme.Space
import com.householdbudget.app.ui.util.GroupedDigitsTransformation
import com.householdbudget.app.ui.util.displayWon
import com.householdbudget.app.ui.util.stripDigits
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

private val nextDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M.d")

/** 시트 대상. rule == null 이면 새로 추가. */
private data class RecurringSheet(val rule: RecurringExpenseEntity? = null)

@Composable
fun RecurringExpenseScreen(
    repository: BudgetRepository,
    budgetViewModel: BudgetViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rules by remember(repository) { repository.observeRecurringExpenses() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var sheet by remember { mutableStateOf<RecurringSheet?>(null) }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppTopBar(title = stringResource(R.string.recurring_title), onBack = onBack)
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = Space.lg)) {
            item {
                Text(
                    text = stringResource(R.string.recurring_intro),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = ScreenHorizontalPadding).padding(bottom = Space.lg),
                )
            }
            if (rules.isEmpty()) {
                item { EmptyState(icon = Icons.Filled.EventRepeat, title = stringResource(R.string.recurring_empty)) }
            } else {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenHorizontalPadding),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = cardBorder(),
                    ) {
                        Column {
                            rules.forEachIndexed { index, rule ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = Space.lg),
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                }
                                RecurringRow(rule) { sheet = RecurringSheet(rule) }
                            }
                        }
                    }
                }
            }
        }
        Button(
            onClick = { sheet = RecurringSheet() },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = ScreenHorizontalPadding, vertical = Space.md)
                .heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.recurring_add)) }
    }

    sheet?.let { target ->
        RecurringSheetContent(repository, budgetViewModel, target.rule, onDismiss = { sheet = null })
    }
}

@Composable
private fun RecurringRow(rule: RecurringExpenseEntity, onClick: () -> Unit) {
    val next = LocalDate.ofEpochDay(rule.nextEpochDay).format(nextDateFormatter)
    val months = rule.remainingMonths
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.recurring_edit_action), role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = rule.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    months == null -> stringResource(R.string.recurring_subtitle_ongoing, rule.dayOfMonth, next)
                    months == 0 -> stringResource(R.string.recurring_subtitle_done, rule.dayOfMonth)
                    else -> stringResource(R.string.recurring_subtitle_months, rule.dayOfMonth, next, months)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = rule.amountMinor.displayWon(),
            style = MaterialTheme.typography.titleMedium,
            color = if (months == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecurringSheetContent(
    repository: BudgetRepository,
    budgetViewModel: BudgetViewModel,
    rule: RecurringExpenseEntity?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val parentsByKind by budgetViewModel.parentsByKind.collectAsStateWithLifecycle()
    val childrenByParent by budgetViewModel.childrenByParent.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(rule?.name.orEmpty()) }
    var amountText by remember { mutableStateOf(rule?.amountMinor?.toString().orEmpty()) }
    var dayText by remember { mutableStateOf(rule?.dayOfMonth?.toString().orEmpty()) }
    // 끝난 항목을 고칠 때 0을 그대로 두면 저장이 안 되므로 비워 둔다(= 끝 없음으로 다시 시작하거나 새 개월 수 입력).
    var monthsText by remember { mutableStateOf(rule?.remainingMonths?.takeIf { it > 0 }?.toString().orEmpty()) }
    var categoryId by remember { mutableStateOf(rule?.categoryId) }
    var error by remember { mutableStateOf(false) }
    // 두 번 눌러 두 번 저장되지 않게, 호출이 끝날 때까지 버튼을 막는다.
    var saving by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var customRequest by remember { mutableStateOf<CustomCategoryRequest?>(null) }
    val hiddenLeafIds by budgetViewModel.hiddenCustomLeafIds.collectAsStateWithLifecycle()

    val amount = amountText.toLongOrNull() ?: 0L
    val day = dayText.toIntOrNull()
    val months = monthsText.toIntOrNull()
    val canSave = name.isNotBlank() && amount > 0 && day in 1..31 && categoryId != null &&
        (monthsText.isEmpty() || months in 1..MAX_RECURRING_MONTHS) && !saving

    fun save() {
        val cat = categoryId ?: return
        if (!canSave) return
        saving = true
        scope.launch {
            if (repository.saveRecurringExpense(rule?.id, name, amount, cat, day!!, months) == RecurringResult.SAVED) {
                onDismiss()
            } else {
                error = true
                saving = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenHorizontalPadding)
                .padding(bottom = Space.xxxl),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(
                text = stringResource(if (rule == null) R.string.recurring_sheet_add else R.string.recurring_sheet_edit),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_RECURRING_NAME); error = false },
                label = { Text(stringResource(R.string.recurring_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
            )
            OutlinedTextField(
                value = amountText,
                // 앞자리 0은 지우고, 콤마는 화면에서만 붙인다(커서 어긋남 방지).
                onValueChange = { amountText = stripDigits(it).trimStart('0').take(12); error = false },
                visualTransformation = GroupedDigitsTransformation,
                label = { Text(stringResource(R.string.edit_amount)) },
                singleLine = true,
                isError = error,
                supportingText = if (error) ({ Text(stringResource(R.string.recurring_error_invalid)) }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(
                    value = dayText,
                    onValueChange = { dayText = stripDigits(it).trimStart('0').take(2); error = false },
                    label = { Text(stringResource(R.string.recurring_day)) },
                    supportingText = { Text(stringResource(R.string.recurring_day_hint)) },
                    isError = dayText.isNotEmpty() && day !in 1..31,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.small,
                )
                OutlinedTextField(
                    value = monthsText,
                    onValueChange = { monthsText = stripDigits(it).trimStart('0').take(3); error = false },
                    label = { Text(stringResource(R.string.recurring_months)) },
                    supportingText = { Text(stringResource(R.string.recurring_months_hint)) },
                    isError = monthsText.isNotEmpty() && months !in 1..MAX_RECURRING_MONTHS,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.small,
                )
            }
            Text(
                text = stringResource(R.string.recurring_category),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            CategoryPicker(
                parents = parentsByKind[CategoryKind.EXPENSE].orEmpty(),
                childrenByParent = childrenByParent,
                selectedLeafId = categoryId,
                onLeafSelected = { categoryId = it.id; error = false },
                hiddenLeafIds = hiddenLeafIds,
                onAddCustom = { customRequest = CustomCategoryRequest.Add(it) },
                onEditCustom = { customRequest = CustomCategoryRequest.Edit(it) },
            )
            Spacer(Modifier.height(Space.xs))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (rule != null) {
                    TextButton(onClick = { showDeleteConfirm = true }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.edit_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { save() },
                    enabled = canSave,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.edit_save)) }
            }
        }
    }

    CustomCategoryDialogs(
        request = customRequest,
        budgetViewModel = budgetViewModel,
        onDismiss = { customRequest = null },
        onCreated = { categoryId = it.id; error = false },
        // 고르던 항목을 지우면 옮겨 간 곳으로 바꿔 둔다(저장된 고정지출은 저장소가 함께 옮긴다).
        onDeleted = { deleted, movedTo -> if (categoryId == deleted.id) categoryId = movedTo.id },
    )

    if (showDeleteConfirm && rule != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            shape = MaterialTheme.shapes.large,
            title = { Text(stringResource(R.string.recurring_delete_confirm_title)) },
            text = { Text(stringResource(R.string.recurring_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        saving = true
                        scope.launch {
                            repository.deleteRecurringExpense(rule.id)
                            onDismiss()
                        }
                    },
                    enabled = !saving,
                ) { Text(stringResource(R.string.edit_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.edit_dismiss)) }
            },
        )
    }
}
