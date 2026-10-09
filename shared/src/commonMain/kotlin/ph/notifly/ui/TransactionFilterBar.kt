package ph.notifly.ui

import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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

private enum class FilterSheet { DATE, ACCOUNT, CATEGORY, APP }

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
 * Dropdown chips for the expanded search view: date, account, category and source app.
 * Each opens a sheet whose choices apply immediately; they keep filtering the list after search collapses.
 */
@Composable
internal fun TransactionSearchFilters(s: TransactionsState, appLabels: Map<String, String>, onChange: (TransactionFilters) -> Unit) {
    val f = s.filters
    var sheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
    val focus = LocalFocusManager.current
    val accountName = { id: Long -> s.accountNames[id] ?: "Deleted account" }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.lg, vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        @Composable
        fun DropdownChip(kind: FilterSheet, name: String, active: Boolean, label: String, icon: DrawableResource) = FilterChip(
            selected = active,
            // Clearing focus drops the keyboard so the sheet is not covered by it.
            onClick = { focus.clearFocus(); sheet = kind },
            // A chosen value replaces the visible name, so TalkBack still announces which filter this is.
            label = { Text(label, Modifier.semantics { contentDescription = if (active) "$name filter, $label" else "$name filter" }, maxLines = 1) },
            leadingIcon = { Icon(painterResource(icon), null, Modifier.size(FilterChipDefaults.IconSize)) },
            trailingIcon = { Icon(painterResource(Res.drawable.symbol_expand_more), null, Modifier.size(FilterChipDefaults.IconSize)) },
        )
        DropdownChip(FilterSheet.DATE, "Date", f.dates != null, f.dates?.let { dateRangeLabel(it) } ?: "Date", Res.drawable.symbol_calendar_today)
        DropdownChip(FilterSheet.ACCOUNT, "Account", f.accountIds.isNotEmpty(), summary(f.accountIds, "Account", "accounts", accountName),
            Res.drawable.symbol_account_balance_wallet)
        DropdownChip(FilterSheet.CATEGORY, "Category", f.categories.isNotEmpty(), summary(f.categories, "Category", "categories") { it },
            Res.drawable.symbol_pie_chart)
        DropdownChip(FilterSheet.APP, "App", f.sourceApps.isNotEmpty(), summary(f.sourceApps, "App", "apps") { appLabel(it, appLabels) },
            Res.drawable.symbol_notifications)
    }
    val dismiss = { sheet = null }
    when (sheet) {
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader("Date", current != null) { onChange(null) }
        Column(Modifier.selectableGroup().padding(bottom = Space.xxl)) {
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
