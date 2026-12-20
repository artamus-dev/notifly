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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import androidx.compose.ui.text.style.TextOverflow
import ph.notifly.data.local.MAX_SAVED_VIEWS
import ph.notifly.data.local.MAX_SAVED_VIEW_NAME
import ph.notifly.data.local.SavedLedgerView
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.Space
import kotlin.time.Clock
import kotlin.time.Instant

private enum class FilterSheet { MAIN, DATE, ACCOUNT, CATEGORY, TAG, APP, VIEWS }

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

internal data class DatePreset(val key: String, val label: String, val range: ClosedRange<LocalDate>)

/** Presets resolve to concrete dates when chosen, so "This month" keeps the days it was picked with. */
internal fun datePresets(today: LocalDate): List<DatePreset> {
    val monthStart = LocalDate(today.year, today.month, 1)
    return listOf(
        DatePreset("last7", "Last 7 days", today.minus(6, DateTimeUnit.DAY)..today),
        DatePreset("last30", "Last 30 days", today.minus(29, DateTimeUnit.DAY)..today),
        DatePreset("thisMonth", "This month", monthStart..today),
        DatePreset("lastMonth", "Last month", monthStart.minus(1, DateTimeUnit.MONTH)..monthStart.minus(1, DateTimeUnit.DAY)),
    )
}

/**
 * A preset the user picked is saved by name, so reopening it later means the same period relative to that day.
 * Custom ranges keep their exact dates, even when they happen to equal a preset.
 */
internal fun TransactionFilters.toSavedView(id: String, name: String, query: String, today: LocalDate) = SavedLedgerView(
    id = id, name = name, needsReview = needsReview, types = types, accountIds = accountIds,
    categories = categories, sourceApps = sourceApps, query = query.trim(), tagIds = tagIds,
    date = dates?.let { range -> datePreset?.let { "preset:$it" } ?: "range:${range.start}..${range.endInclusive}" }.orEmpty())

/**
 * Hide interest & cashback is an app-wide setting, so a view neither stores nor changes it; [hideRewards] carries the current one.
 * Throws [IllegalArgumentException] when the view names a date preset this version no longer has.
 */
internal fun SavedLedgerView.toFilters(today: LocalDate, hideRewards: Boolean): TransactionFilters {
    val preset = date.takeIf { it.startsWith("preset:") }?.removePrefix("preset:")?.let { key ->
        requireNotNull(datePresets(today).firstOrNull { it.key == key }) {
            "This view uses a date range that is no longer available. Edit it from Filters."
        }
    }
    val range = preset?.range ?: date.takeIf { it.startsWith("range:") }?.removePrefix("range:")?.split("..")
        ?.let { LocalDate.parse(it[0])..LocalDate.parse(it[1]) }
    return TransactionFilters(needsReview, types, accountIds, categories, sourceApps, range, hideRewards, preset?.key, tagIds)
}

/** Choices that no longer have any transaction (deleted account, unused category, deleted tag) so the user can see why a view is empty. */
internal fun SavedLedgerView.unmatchedChoices(s: TransactionsState) =
    accountIds.count { it !in s.accountOptions } + categories.count { it !in s.categoryOptions } + sourceApps.count { it !in s.appOptions } +
        tagIds.count { it !in s.tagNames }

/**
 * Filters for a `transactions?filter=` link: `review`, `tag:ID:START:END` from Stats, or from the weekly summary
 * `transfers:START:END` and `category:START:END:NAME` (expenses only; the name may itself contain colons). Dates are inclusive ISO dates.
 */
internal fun ledgerLinkFilters(link: String?): TransactionFilters {
    if (link == "review") return TransactionFilters(needsReview = true)
    val parts = link?.split(':', limit = 4) ?: return TransactionFilters()
    return runCatching {
        fun dates(from: String, to: String) = (LocalDate.parse(from)..LocalDate.parse(to)).also { require(it.start <= it.endInclusive) }
        when {
            parts.size == 2 && parts[0] == "review" -> TransactionFilters(needsReview = true, accountIds = setOf(parts[1].toLong()))
            parts.size == 4 && parts[0] == "tag" -> TransactionFilters(tagIds = setOf(parts[1].toLong()), dates = dates(parts[2], parts[3]))
            parts.size == 3 && parts[0] == "transfers" -> TransactionFilters(types = setOf(TransactionType.TRANSFER), dates = dates(parts[1], parts[2]))
            parts.size == 4 && parts[0] == "category" && parts[3].isNotEmpty() ->
                TransactionFilters(types = setOf(TransactionType.EXPENSE), categories = setOf(parts[3]), dates = dates(parts[1], parts[2]))
            else -> TransactionFilters()
        }
    }.getOrDefault(TransactionFilters())
}

internal class SavedViewActions(val views: List<SavedLedgerView>, val open: (SavedLedgerView) -> Unit,
                                val save: (String) -> Unit, val rename: (String, String) -> Unit, val delete: (String) -> Unit)

/**
 * One filter entry point for the ledger and expanded search; selections apply immediately and combine.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionFiltersBar(s: TransactionsState, appLabels: Map<String, String>, onChange: (TransactionFilters) -> Unit,
                                  modifier: Modifier = Modifier, views: SavedViewActions? = null) {
    val f = s.filters
    var sheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
    val focus = LocalFocusManager.current
    val accountName = { id: Long -> s.accountNames[id] ?: "Deleted account" }
    val tagName = { id: Long -> s.tagNames[id] ?: "Deleted tag" }
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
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
        if (views != null) AssistChip(onClick = { focus.clearFocus(); sheet = FilterSheet.VIEWS },
            label = { Text(if (views.views.isEmpty()) "Saved views" else "Saved views · ${views.views.size}") },
            leadingIcon = { Icon(painterResource(Res.drawable.symbol_star), null, Modifier.size(AssistChipDefaults.IconSize)) })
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
                item { FilterOption("Tag", summary(f.tagIds, "Any tag", "tags", tagName), Res.drawable.symbol_sell) { sheet = FilterSheet.TAG } }
                item { FilterOption("App", summary(f.sourceApps, "Any app", "apps") { appLabel(it, appLabels) }, Res.drawable.symbol_notifications) { sheet = FilterSheet.APP } }
            }
        }
        FilterSheet.VIEWS -> if (views != null) FoldAwareBottomSheet(onDismissRequest = dismiss) {
            val canSave = (f.copy(hideRewards = false) != TransactionFilters() || s.query.isNotBlank()) && views.views.size < MAX_SAVED_VIEWS
            val today = remember { today() }
            Row(Modifier.fillMaxWidth().padding(start = Space.xxl, end = Space.md), verticalAlignment = Alignment.CenterVertically) {
                Text("Saved views", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                TextButton(onClick = { draft = ""; naming = "" }, enabled = canSave) { Text("Save current") }
            }
            Text(when {
                views.views.size >= MAX_SAVED_VIEWS -> "You can save up to $MAX_SAVED_VIEWS views. Delete one to save another."
                views.views.isEmpty() -> "No saved views yet. Set filters or a search, then choose Save current."
                !canSave -> "Set filters or a search to save them as a view."
                else -> "Reopen a view to restore its filters and search."
            }, Modifier.padding(horizontal = Space.xxl, vertical = Space.xs), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.padding(bottom = Space.xxl)) {
                items(views.views, key = { it.id }) { view ->
                    val restored = runCatching { view.toFilters(today, f.hideRewards) }.getOrNull()
                    val unmatched = view.unmatchedChoices(s)
                    val parts = listOfNotNull(
                        view.query.takeIf(String::isNotBlank)?.let { "“$it”" },
                        view.types.takeIf { it.isNotEmpty() }?.joinToString("/") { it.filterLabel() },
                        "Needs review".takeIf { view.needsReview },
                        if (restored == null) "Date unavailable" else restored.dates?.let { dateRangeLabel(it, today) },
                        summary(view.accountIds, "", "accounts", accountName).takeIf(String::isNotEmpty),
                        summary(view.categories, "", "categories") { it }.takeIf(String::isNotEmpty),
                        summary(view.tagIds, "", "tags", tagName).takeIf(String::isNotEmpty),
                        summary(view.sourceApps, "", "apps") { appLabel(it, appLabels) }.takeIf(String::isNotEmpty),
                    )
                    // The open target and the row actions are siblings so each stays separately focusable for TalkBack.
                    Row(Modifier.fillMaxWidth().padding(end = Space.md), verticalAlignment = Alignment.CenterVertically) {
                        ListItem(
                            headlineContent = { Text(view.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(parts.joinToString(" · ").ifEmpty { "No filters" } +
                                if (unmatched > 0) " · $unmatched ${if (unmatched == 1) "choice matches" else "choices match"} no transactions" else "",
                                maxLines = 3, overflow = TextOverflow.Ellipsis) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.weight(1f).clickable(onClickLabel = "Open ${view.name}", role = Role.Button) { views.open(view); dismiss() },
                        )
                        IconTooltip("Rename ${view.name}") { IconButton(onClick = { draft = view.name; naming = view.id }) {
                            Icon(painterResource(Res.drawable.symbol_edit), "Rename ${view.name}") } }
                        IconTooltip("Delete ${view.name}") { IconButton(onClick = { deleting = view.id }) {
                            Icon(painterResource(Res.drawable.symbol_delete), "Delete ${view.name}") } }
                    }
                }
            }
        }
        FilterSheet.DATE -> DateSheet(f.dates, { range, preset -> onChange(f.copy(dates = range, datePreset = preset)) }, dismiss)
        FilterSheet.ACCOUNT -> MultiSelectSheet("Accounts", s.accountOptions, f.accountIds, accountName,
            { onChange(f.copy(accountIds = it)) }, dismiss)
        FilterSheet.CATEGORY -> MultiSelectSheet("Categories", s.categoryOptions, f.categories, { it },
            { onChange(f.copy(categories = it)) }, dismiss)
        FilterSheet.TAG -> MultiSelectSheet("Tags", s.tagOptions, f.tagIds, tagName,
            { onChange(f.copy(tagIds = it)) }, dismiss)
        FilterSheet.APP -> MultiSelectSheet("Apps", s.appOptions, f.sourceApps, { appLabel(it, appLabels) },
            { onChange(f.copy(sourceApps = it)) }, dismiss)
        null -> Unit
    }
    val target = naming
    if (views != null && target != null) {
        val name = draft.trim()
        val taken = views.views.any { it.id != target && it.name.equals(name, ignoreCase = true) }
        AlertDialog(onDismissRequest = { naming = null }, title = { Text(if (target.isEmpty()) "Save view" else "Rename view") },
            text = { OutlinedTextField(draft, { draft = it.take(MAX_SAVED_VIEW_NAME).trimEnd { c -> c.isHighSurrogate() } }, label = { Text("View name") }, singleLine = true,
                isError = taken, supportingText = { if (taken) Text("A saved view with this name already exists.") }) },
            confirmButton = { TextButton(enabled = name.isNotEmpty() && !taken, onClick = {
                naming = null
                if (target.isEmpty()) views.save(name) else views.rename(target, name)
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } })
    }
    deleting?.let { id ->
        val view = views?.views?.find { it.id == id }
        // A restored id can arrive before the list loads, so an unknown one just shows nothing.
        if (view != null) AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete saved view?") },
            text = { Text("“${view.name}” is removed. Your transactions are not affected.") },
            confirmButton = { TextButton(onClick = { deleting = null; views?.delete(id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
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
private fun DateSheet(current: ClosedRange<LocalDate>?, onChange: (ClosedRange<LocalDate>?, String?) -> Unit, onDismiss: () -> Unit) {
    val today = remember { today() }
    val presets = remember(today) { datePresets(today) }
    var custom by rememberSaveable { mutableStateOf(false) }
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader("Date", current != null) { onChange(null, null) }
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup().padding(bottom = Space.xxl)) {
            @Composable
            fun Option(label: String, supporting: String?, chosen: Boolean, onClick: () -> Unit) = ListItem(
                headlineContent = { Text(label) },
                supportingContent = supporting?.let { { Text(it) } },
                leadingContent = { RadioButton(chosen, onClick = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick),
            )
            Option("Any time", null, current == null) { onChange(null, null); onDismiss() }
            presets.forEach { (key, label, range) ->
                Option(label, dateRangeLabel(range, today), current == range) { onChange(range, key); onDismiss() }
            }
            val isCustom = current != null && presets.none { it.range == current }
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
                    if (start != null) onChange(start..(state.selectedEndDateMillis?.let(toDate) ?: start), null)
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
