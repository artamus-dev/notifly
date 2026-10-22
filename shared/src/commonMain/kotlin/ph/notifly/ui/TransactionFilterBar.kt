package ph.notifly.ui

import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.Space
import kotlin.time.Clock
import kotlin.time.Instant

private enum class FilterSheet { MAIN, DATE, ACCOUNT, CATEGORY, APP }

internal fun TransactionType.filterLabel() = when (this) {
    TransactionType.INCOME -> "Income"
    TransactionType.EXPENSE -> "Expense"
    TransactionType.TRANSFER -> "Transfer"
}

internal fun TransactionType.filterIcon() = when (this) {
    TransactionType.INCOME -> Res.drawable.symbol_south_west
    TransactionType.EXPENSE -> Res.drawable.symbol_north_east
    TransactionType.TRANSFER -> Res.drawable.symbol_swap_horiz
}

private fun appLabel(app: String?, appLabels: Map<String, String>) = app?.let { appLabels[it] ?: it } ?: "Manual"

/** Names one choice, or counts several. */
private fun <T> summary(selected: Set<T>, empty: String, plural: String, name: (T) -> String) = when (selected.size) {
    0 -> empty
    1 -> name(selected.first())
    else -> "${selected.size} $plural"
}

internal fun dateRangeLabel(range: ClosedRange<LocalDate>, today: LocalDate = today()): String {
    val text = if (range.start == range.endInclusive) shortDate(range.start) else "${shortDate(range.start)} – ${shortDate(range.endInclusive)}"
    return if (range.start.year == today.year && range.endInclusive.year == today.year) text else "$text, ${range.endInclusive.year}"
}

private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

/** Presets resolve to concrete dates when chosen, so "This month" keeps the days it was picked with. */
private fun datePresets(today: LocalDate): List<Pair<String, ClosedRange<LocalDate>>> {
    val monthStart = LocalDate(today.year, today.month, 1)
    return listOf(
        "Last 7 days" to today.minus(6, DateTimeUnit.DAY)..today,
        "Last 30 days" to today.minus(29, DateTimeUnit.DAY)..today,
        "This month" to monthStart..today,
        "Last month" to monthStart.minus(1, DateTimeUnit.MONTH)..monthStart.minus(1, DateTimeUnit.DAY),
    )
}

/**
 * One filter entry point for the ledger and expanded search; selections apply immediately and combine.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionFiltersBar(s: TransactionsState, appLabels: Map<String, String>, onChange: (TransactionFilters) -> Unit,
                                  modifier: Modifier = Modifier) {
    val f = s.filters
    var sheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
    val focus = LocalFocusManager.current
    val accountName = { id: Long -> s.accountNames[id] ?: "Deleted account" }
    val activeCount = f.searchCount + f.types.size + (if (f.needsReview) 1 else 0) + (if (f.hideRewards) 1 else 0)
    FlowRow(modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        FilterChip(selected = f == TransactionFilters(), onClick = { onChange(TransactionFilters()) },
            label = { Text("All") }, leadingIcon = { Icon(painterResource(Res.drawable.symbol_list), null, Modifier.size(FilterChipDefaults.IconSize)) })
        FilterChip(selected = f.needsReview, onClick = { onChange(f.copy(needsReview = !f.needsReview)) },
            label = { Text("Needs review") }, leadingIcon = { Icon(painterResource(Res.drawable.symbol_pending_actions), null, Modifier.size(FilterChipDefaults.IconSize)) })
        FilterChip(selected = sheet != null, onClick = { focus.clearFocus(); sheet = FilterSheet.MAIN },
            label = { Text(if (activeCount == 0) "Filters" else "Filters · $activeCount") },
            modifier = Modifier.semantics { contentDescription = if (activeCount == 0) "Filters" else "Filters, $activeCount active" })
    }
    val dismiss = { sheet = null }
    when (sheet) {
        FilterSheet.MAIN -> FoldAwareBottomSheet(onDismissRequest = dismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            SheetHeader("Filters", activeCount > 0) { onChange(TransactionFilters()) }
            LazyColumn(Modifier.padding(bottom = Space.xxl)) {
                item { Text("Transaction type", Modifier.padding(start = Space.xxl, top = Space.sm, bottom = Space.xs),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.xxl), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    TransactionType.entries.forEach { type ->
                        FilterChip(type in f.types, { onChange(f.copy(types = if (type in f.types) f.types - type else f.types + type)) },
                            label = { Text(type.filterLabel()) }, leadingIcon = { Icon(painterResource(type.filterIcon()), null, Modifier.size(FilterChipDefaults.IconSize)) })
                    }
                } }
                item { ListItem(headlineContent = { Text("Hide interest & cashback") },
                    supportingContent = { Text("Exclude reward and interest transactions from results.") },
                    trailingContent = { Switch(f.hideRewards, { onChange(f.copy(hideRewards = it)) }, modifier = Modifier.semantics { contentDescription = "Hide interest and cashback" }) }) }
                item { Text("Other filters", Modifier.padding(start = Space.xxl, top = Space.md, bottom = Space.xs),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { FilterOption("Date", f.dates?.let(::dateRangeLabel), Res.drawable.symbol_calendar_today) { sheet = FilterSheet.DATE } }
                item { FilterOption("Account", summary(f.accountIds, "Any account", "accounts", accountName), Res.drawable.symbol_account_balance_wallet) { sheet = FilterSheet.ACCOUNT } }
                item { FilterOption("Category", summary(f.categories, "Any category", "categories") { it }, Res.drawable.symbol_pie_chart) { sheet = FilterSheet.CATEGORY } }
                item { FilterOption("App", summary(f.sourceApps, "Any app", "apps") { appLabel(it, appLabels) }, Res.drawable.symbol_notifications) { sheet = FilterSheet.APP } }
            }
        }
        FilterSheet.DATE -> DateSheet(f.dates, { onChange(f.copy(dates = it)) }, dismiss)
        FilterSheet.ACCOUNT -> MultiSelectSheet("Accounts", s.accountOptions, f.accountIds, accountName,
            { onChange(f.copy(accountIds = it)) }, dismiss)
        FilterSheet.CATEGORY -> MultiSelectSheet("Categories", s.categoryOptions, f.categories, { it },
            { onChange(f.copy(categories = it)) }, dismiss)
        FilterSheet.APP -> MultiSelectSheet("Apps", s.appOptions, f.sourceApps, { appLabel(it, appLabels) },
            { onChange(f.copy(sourceApps = it)) }, dismiss)
        null -> Unit
    }
}

@Composable
private fun FilterOption(name: String, value: String?, icon: DrawableResource, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(name) }, supportingContent = value?.let { { Text(it) } },
    leadingContent = { Icon(painterResource(icon), null) }, trailingContent = { Icon(painterResource(Res.drawable.symbol_chevron_right), null) },
    modifier = Modifier.clickable(onClick = onClick),
)

@Composable
private fun SheetHeader(title: String, canClear: Boolean, clear: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = Space.xxl, end = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = clear, enabled = canClear) { Text("Clear") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> MultiSelectSheet(title: String, options: List<T>, selected: Set<T>, label: (T) -> String,
                                 onChange: (Set<T>) -> Unit, onDismiss: () -> Unit) {
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader(title, selected.isNotEmpty()) { onChange(emptySet()) }
        // A choice that no longer has rows (e.g. its last transaction was deleted) stays listed so it can be cleared.
        val shown = options + selected.filterNot { it in options }
        if (shown.isEmpty()) Text("Nothing to filter by yet.", Modifier.padding(Space.xxl),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.padding(bottom = Space.xxl)) {
            items(shown) { option ->
                val checked = option in selected
                ListItem(
                    headlineContent = { Text(label(option)) },
                    leadingContent = { Checkbox(checked, onCheckedChange = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.toggleable(checked, role = Role.Checkbox) { onChange(if (it) selected + option else selected - option) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateSheet(current: ClosedRange<LocalDate>?, onChange: (ClosedRange<LocalDate>?) -> Unit, onDismiss: () -> Unit) {
    val today = remember { today() }
    val presets = remember(today) { datePresets(today) }
    var custom by rememberSaveable { mutableStateOf(false) }
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader("Date", current != null) { onChange(null) }
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup().padding(bottom = Space.xxl)) {
            @Composable
            fun Option(label: String, supporting: String?, chosen: Boolean, onClick: () -> Unit) = ListItem(
                headlineContent = { Text(label) },
                supportingContent = supporting?.let { { Text(it) } },
                leadingContent = { RadioButton(chosen, onClick = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick),
            )
            Option("Any time", null, current == null) { onChange(null); onDismiss() }
            presets.forEach { (label, range) ->
                Option(label, dateRangeLabel(range, today), current == range) { onChange(range); onDismiss() }
            }
            val isCustom = current != null && presets.none { it.second == current }
            Option("Custom range", current?.takeIf { isCustom }?.let { dateRangeLabel(it, today) } ?: "Pick start and end dates", isCustom) { custom = true }
        }
    }
    if (custom) {
        // The picker works in UTC midnights; converting through UTC keeps the chosen calendar days intact.
        val toMillis = { date: LocalDate -> date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() }
        val toDate = { ms: Long -> Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date }
        val state = rememberDateRangePickerState(current?.start?.let(toMillis), current?.endInclusive?.let(toMillis))
        DatePickerDialog(
            onDismissRequest = { custom = false },
            confirmButton = {
                TextButton(enabled = state.selectedStartDateMillis != null, onClick = {
                    val start = state.selectedStartDateMillis?.let(toDate)
                    if (start != null) onChange(start..(state.selectedEndDateMillis?.let(toDate) ?: start))
                    custom = false
                    onDismiss()
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("Cancel") } },
        ) {
            DateRangePicker(state, Modifier.weight(1f), title = {
                Text("Select dates", Modifier.padding(start = Space.xxl, end = Space.md, top = Space.lg))
            })
        }
    }
}
