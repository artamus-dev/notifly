@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.voice

private val WideButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

/** Rows each Home carousel card shows before "See all". */
internal const val HOME_PLANNER_ROWS = 3

enum class PlannerTab { TODOS, NOTES }

/** Daily, weekly and monthly to-dos with their spending progress, and notes, on two tabs. */
@Composable
fun PlannerScreen(model: PlannerModel, initialTab: PlannerTab, animated: Boolean) {
    val s by model.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var showEnded by rememberSaveable { mutableStateOf(false) }
    val todoList = rememberLazyListState()
    val noteList = rememberLazyListState()
    Scaffold(
        topBar = {
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                Tab(selected = tab == PlannerTab.TODOS, onClick = { tab = PlannerTab.TODOS }, text = { Text("Missions") })
                Tab(selected = tab == PlannerTab.NOTES, onClick = { tab = PlannerTab.NOTES }, text = { Text("Notes") })
            }
        },
        floatingActionButton = {
            val list = if (tab == PlannerTab.TODOS) todoList else noteList
            if (tab == PlannerTab.TODOS) AddTransactionFab("New mission", expanded = !list.canScrollBackward) { model.navigate("todo-edit/0") }
            else AddTransactionFab("New note", expanded = !list.canScrollBackward) { model.navigate("note-edit/0") }
        },
    ) { padding ->
        ReadContent(model, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (s.loaded) when (tab) {
                PlannerTab.TODOS -> if (s.todos.isEmpty() && s.ended.isEmpty()) NoTodos(model) else LazyColumn(Modifier.fillMaxSize(), state = todoList,
                    contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.md, bottom = FAB_CLEARANCE)) {
                    TodoPeriod.entries.forEach { period ->
                        val rows = s.of(period)
                        item(key = "header:$period") {
                            PeriodHeader(period, rows) { model.navigate("todo-edit/0?period=${period.name}") }
                        }
                        if (rows.isEmpty()) item(key = "empty:$period") {
                            Text(emptyPeriodLine(period), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Space.lg, vertical = Space.sm))
                        }
                        items(rows, key = { "todo:${it.todo.id}" }) { p ->
                            TodoRow(p, s, animated, { model.toggle(p) }, if (animated) Modifier.animateItem() else Modifier) {
                                model.navigate("todo/${p.todo.id}")
                            }
                        }
                    }
                    if (s.ended.isNotEmpty()) {
                        item(key = "ended") {
                            TextButton(onClick = { showEnded = !showEnded }, modifier = Modifier.padding(top = Space.lg).heightIn(min = 48.dp)) {
                                Text(if (showEnded) "Hide ended" else "Show ended (${s.ended.size})")
                            }
                        }
                        if (showEnded) items(s.ended, key = { "todo:${it.todo.id}" }) { p ->
                            TodoRow(p, s, animated, null, if (animated) Modifier.animateItem() else Modifier) { model.navigate("todo/${p.todo.id}") }
                        }
                    }
                }
                PlannerTab.NOTES -> if (s.notes.isEmpty()) NoNotes(model) else LazyColumn(Modifier.fillMaxSize(), state = noteList,
                    contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.md, bottom = FAB_CLEARANCE)) {
                    items(s.notes, key = { "note:${it.id}" }) { note ->
                        NoteRow(note, { model.setPinned(note, it) }, if (animated) Modifier.animateItem() else Modifier) { model.navigate("note-edit/${note.id}") }
                    }
                }
            }
        }
    }
}

private fun emptyPeriodLine(period: TodoPeriod) = when (period) {
    TodoPeriod.DAILY -> "Nothing for today."
    TodoPeriod.WEEKLY -> "Nothing for this week."
    TodoPeriod.MONTHLY -> "Nothing for this month."
}

@Composable
private fun PeriodHeader(period: TodoPeriod, rows: List<TodoProgress>, add: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = Space.lg), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(period.title(), style = MaterialTheme.typography.titleMedium)
            if (rows.isNotEmpty()) Text("${rows.count { it.done }} of ${rows.size} done", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconTooltip("Add to ${period.title().lowercase()}") {
            IconButton(onClick = add) { Icon(painterResource(Res.drawable.symbol_add), "Add to ${period.title().lowercase()}") }
        }
    }
}

@Composable
private fun NoTodos(model: PlannerModel) = PlannerEmpty(Res.drawable.symbol_checklist, "Plan your payments and spending",
    "Tick off daily, weekly and monthly missions, or track a count or amount from confirmed expenses and explicitly linked transfers.",
    "New mission") { model.navigate("todo-edit/0") }

@Composable
private fun NoNotes(model: PlannerModel) = PlannerEmpty(Res.drawable.symbol_sticky_note_2, "Keep a note",
    "Jot down promo terms, shopping lists or anything else. Notes stay on this device.", "New note") { model.navigate("note-edit/0") }

@Composable
private fun PlannerEmpty(icon: org.jetbrains.compose.resources.DrawableResource, title: String, body: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(painterResource(icon), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.voice, textAlign = TextAlign.Center, modifier = Modifier.padding(top = Space.md))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = Space.sm))
        Button(onClick = onAction, modifier = Modifier.padding(top = Space.lg).heightIn(min = 48.dp)) { Text(action) }
    }
}

/**
 * A to-do: a checkbox when it is ticked by hand ([toggle] null makes it read-only), else its spending progress.
 * Tapping the row opens the editor.
 */
@Composable
internal fun TodoRow(p: TodoProgress, s: PlannerState, animated: Boolean, toggle: (() -> Unit)?, modifier: Modifier = Modifier, open: () -> Unit) {
    val line = todoLine(p, s.categories, s.accounts, s.hideAmounts)
    val fraction by animateFloatAsState(p.fraction, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    val tracked = p.todo.kind != TodoKind.CHECK
    ListItem(
        onClick = open,
        modifier = modifier.fillMaxWidth(),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0f)),
        leadingContent = {
            if (!tracked) Checkbox(checked = p.done, onCheckedChange = toggle?.let { { _ -> it() } }, enabled = toggle != null && !p.doneByTag,
                modifier = Modifier.semantics { contentDescription = p.todo.title })
            else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(if (p.done) Res.drawable.symbol_check else Res.drawable.symbol_payments), null,
                    tint = if (p.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        content = {
            Text(p.todo.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (p.done && !tracked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        },
        supportingContent = {
            Column {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tracked) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
            }
        },
        trailingContent = p.figure()?.let { figure -> { Text(figure, style = MaterialTheme.typography.titleMedium.tabular()) } },
    )
}

/** The text a note row shows under its heading: the body, minus the first line when that line is the heading. */
internal fun Note.preview(): String {
    val text = body.trim()
    return if (title.isBlank()) text.lineSequence().drop(1).joinToString(" ").trim() else text.replace('\n', ' ')
}

@Composable
private fun NoteRow(note: Note, pin: (Boolean) -> Unit, modifier: Modifier, open: () -> Unit) {
    ListItem(
        onClick = open,
        modifier = modifier.fillMaxWidth(),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0f)),
        leadingContent = { Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(Res.drawable.symbol_sticky_note_2), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        content = { Text(note.heading, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = note.preview().takeIf { it.isNotEmpty() }?.let { text -> {
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        } },
        trailingContent = {
            val label = if (note.pinned) "Unpin" else "Pin"
            IconTooltip(label) {
                IconToggleButton(checked = note.pinned, onCheckedChange = pin) {
                    Icon(painterResource(if (note.pinned) Res.drawable.symbol_push_pin_filled else Res.drawable.symbol_push_pin), label,
                        tint = if (note.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    )
}

/** What the mission detail's row selection does: tag more transactions to the mission, or take tags off. */
private enum class MissionSelection { ASSIGN, UNASSIGN }

/**
 * A mission's counted and in-review transactions. Assign mode lists eligible untagged rows to select and tag in one go;
 * unassign mode (from the button or a long press on a tagged row) selects tagged rows to untag. Rows counted only by
 * category or account have no tag to remove, so they aren't selectable.
 */
@Composable
fun TodoDetailScreen(model: PlannerModel, id: Long, appLabels: Map<String, String>) {
    val s by model.state.collectAsState()
    var mode by rememberSaveable(id) { mutableStateOf<MissionSelection?>(null) }
    var selectedIds by rememberSaveable(id, stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    val close = { mode = null; selectedIds = emptySet() }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = mode != null, onBackCompleted = close)
    ReadContent(model, Modifier.fillMaxSize()) {
        val p = s.progress(id)
        if (!s.loaded) return@ReadContent
        if (p == null) {
            Text("Mission no longer exists.", Modifier.padding(Space.lg))
            return@ReadContent
        }
        val zone = TimeZone.currentSystemDefault()
        val candidates = remember(mode, p, s.transactions, zone) {
            if (mode == MissionSelection.ASSIGN) s.transactions.filter { p.canAttach(it, zone) }.sortedByDescending { it.occurredAt }
            else emptyList()
        }
        val tagged = remember(p) { (p.counted + p.pending).filter { it.todoId == id }.map { it.id }.toSet() }
        val selectable = if (mode == MissionSelection.ASSIGN) candidates.map { it.id }.toSet() else tagged
        // Rows that stop qualifying (deleted, re-tagged elsewhere, moved out of the period) drop out of the selection.
        LaunchedEffect(selectable) { selectedIds = selectedIds.intersect(selectable) }
        val toggle = { t: Transaction -> selectedIds = if (t.id in selectedIds) selectedIds - t.id else selectedIds + t.id }
        val ended = p.todo.endedBy(s.today)
        Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f)) {
        val stackAmount = maxWidth < TransactionRowStackWidth
        @Composable
        fun DetailRow(transaction: Transaction) {
            val choosing = mode == MissionSelection.UNASSIGN && transaction.id in tagged
            TransactionRow(transaction, appLabels, open = { model.navigate("edit/${transaction.id}") }, accountNames = s.accounts,
                hideAmount = s.hideAmounts, stackAmount = stackAmount, selectionMode = choosing, selected = transaction.id in selectedIds,
                onToggleSelection = { toggle(transaction) },
                onLongClick = if (mode == null && transaction.id in tagged) { { mode = MissionSelection.UNASSIGN; selectedIds = setOf(transaction.id) } } else null,
                modifier = if (mode == null && transaction.id in tagged) Modifier.semantics {
                    customActions = listOf(CustomAccessibilityAction("Unassign from mission") { model.unassign(id, listOf(transaction.id)); true })
                } else Modifier)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item {
                Text(p.todo.title, style = MaterialTheme.typography.headlineSmall)
                Text(todoLine(p, s.categories, s.accounts, s.hideAmounts), style = MaterialTheme.typography.bodyMedium)
                val (start, end) = p.window.start to p.window.endInclusive
                val year = if (end.year != s.today.year) " ${end.year}" else ""
                Text(if (start == end) shortDate(start) + year else "${shortDate(start)} – ${shortDate(end)}$year",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { model.navigate("todo-edit/$id") }) { Text("Edit mission") }
                if (p.todo.kind == TodoKind.CHECK) TextButton(onClick = { model.toggle(p) }, enabled = !p.doneByTag && !ended) {
                    Text(if (p.done) "Mark incomplete" else "Mark done")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (!ended) OutlinedButton(onClick = { mode = if (mode == MissionSelection.ASSIGN) null else MissionSelection.ASSIGN; selectedIds = emptySet() },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(if (mode == MissionSelection.ASSIGN) "Close assign list" else "Assign transactions") }
                    if (tagged.isNotEmpty() && mode != MissionSelection.ASSIGN) OutlinedButton(
                        onClick = { mode = if (mode == MissionSelection.UNASSIGN) null else MissionSelection.UNASSIGN; selectedIds = emptySet() },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(if (mode == MissionSelection.UNASSIGN) "Cancel unassign" else "Unassign transactions") }
                }
                if (mode == MissionSelection.UNASSIGN) Text("Select assigned transactions to remove from this mission. Expenses it counts by category or account keep counting.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (mode == MissionSelection.ASSIGN) {
                item {
                    Text("Eligible (${candidates.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text("Untagged expenses and transfers in this period. Transactions in review count once confirmed. To move a transaction from another mission, unassign it there first.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (candidates.isEmpty()) item { Text("No other eligible expenses or transfers in this period.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(candidates, key = { "assign:${it.id}" }) { transaction ->
                    TransactionRow(transaction, appLabels, open = {}, accountNames = s.accounts, hideAmount = s.hideAmounts, stackAmount = stackAmount,
                        selectionMode = true, selected = transaction.id in selectedIds, onToggleSelection = { toggle(transaction) })
                }
            }
            item { Text("Counted (${p.countDone})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) }
            if (p.counted.isEmpty()) item { Text("No counted transactions in this period.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(p.counted, key = { "counted:${it.id}" }) { DetailRow(it) }
            item {
                Text("In review (${p.countPending})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text("These transactions do not count until confirmed.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(p.pending, key = { "pending:${it.id}" }) { DetailRow(it) }
        }
        }
        mode?.let { current ->
            MissionSelectionBar(selectedIds.size, if (current == MissionSelection.ASSIGN) "Assign" else "Unassign", enabled = !busy && selectedIds.isNotEmpty(),
                cancel = close) {
                busy = true
                val chosen = selectedIds
                val job = if (current == MissionSelection.ASSIGN) model.attach(id, chosen, close) else model.unassign(id, chosen, close)
                job.invokeOnCompletion { busy = false }
            }
        }
        }
    }
}

/** The bottom bar while choosing rows on a mission: how many are chosen, Cancel, and the action. */
@Composable
private fun MissionSelectionBar(count: Int, action: String, enabled: Boolean, cancel: () -> Unit, apply: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.lg, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("$count selected", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
            Button(onClick = apply, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (count > 0) "$action $count" else action)
            }
        }
    }
}

@Composable
fun TodoEditorScreen(model: TodoEditorModel) {
    ReadContent(model, Modifier.fillMaxSize()) { TodoEditorContent(model) }
}

@Composable
private fun TodoEditorContent(model: TodoEditorModel) {
    val s by model.state.collectAsState()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    val countFocus = remember { FocusRequester() }
    val minEachFocus = remember { FocusRequester() }
    val targetFocus = remember { FocusRequester() }
    LaunchedEffect(s.titleError, s.countError, s.minEachError, s.targetError) {
        when {
            s.titleError != null -> titleFocus.requestFocus()
            s.countError != null -> countFocus.requestFocus()
            s.minEachError != null -> minEachFocus.requestFocus()
            s.targetError != null -> targetFocus.requestFocus()
        }
    }
    if (!s.loaded) return
    StickyActionScaffold(actions = {
        Button(onClick = model::save, enabled = !s.saving, modifier = WideButton) { Text("Save mission") }
    }, topBarAction = { TextButton(onClick = model::save, enabled = !s.saving) { Text("Save mission") } }) { contentModifier ->
        Column(contentModifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.lg, vertical = Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            OutlinedTextField(s.title, { v -> model.edit { copy(title = v) } }, label = { Text("Mission") }, singleLine = true,
                placeholder = { Text(if (s.tracksSpending) "Card promo: 5 fuel top-ups" else "Log cash spending") },
                isError = s.titleError != null, supportingText = { Text(s.titleError ?: "${s.title.length}/$TODO_TITLE_MAX") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(titleFocus))
            LabeledChoice("List") {
                Segments(listOf("Daily", "Weekly", "Monthly"), s.period.ordinal) { i -> model.edit { copy(period = TodoPeriod.entries[i]) } }
            }
            LabeledChoice("Type") {
                Segments(listOf("Tick off", "Count transactions", "Amount total"), s.kind.ordinal) { i -> model.edit { copy(kind = TodoKind.entries[i]) } }
                Text(when (s.kind) {
                    TodoKind.CHECK -> "Tick it off yourself, or link a confirmed expense or transfer."
                    TodoKind.SPEND_COUNT -> "Ticks itself after enough confirmed expenses or linked transfers, like 3 card payments."
                    TodoKind.SPEND_TOTAL -> "Ticks itself once confirmed expenses and linked transfers reach the target amount."
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Space.xs))
            }
            if (s.kind == TodoKind.SPEND_COUNT) {
                OutlinedTextField(s.count, { v -> if (v.length <= 2 && v.all(Char::isDigit)) model.edit { copy(count = v) } },
                    label = { Text("How many times") }, singleLine = true, isError = s.countError != null,
                    supportingText = s.countError?.let { { Text(it) } }, placeholder = { Text("5") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().focusRequester(countFocus))
                MoneyField(s.minEach, { v -> model.edit { copy(minEach = v) } }, label = { Text("Minimum each (optional)") },
                    isError = s.minEachError != null, supportingText = { Text(s.minEachError ?: "Smaller transactions don't count.") },
                    placeholder = { Text("500.00") }, modifier = Modifier.fillMaxWidth().focusRequester(minEachFocus))
            }
            if (s.kind == TodoKind.SPEND_TOTAL) MoneyField(s.target, { v -> model.edit { copy(target = v) } }, label = { Text("Target amount") },
                isError = s.targetError != null, supportingText = s.targetError?.let { { Text(it) } }, placeholder = { Text("15000.00") },
                modifier = Modifier.fillMaxWidth().focusRequester(targetFocus))
            if (s.tracksSpending) {
                ChoiceField("Category", s.categoryId?.let { id -> s.categories.find { it.id == id }?.name ?: "Removed category" } ?: "Any category",
                    listOf<Long?>(null) + s.categories.recommended(LocalCategoryChoices.current).map { it.id }, emptyLabel = "categories", searchable = s.categories.size > 8,
                    label = { id -> id?.let { s.categories.find { c -> c.id == it }?.name } ?: "Any category" }) { id -> model.edit { copy(categoryId = id) } }
                ChoiceField("Account", s.accountId?.let { s.accounts[it] ?: "Removed account" } ?: "Any account", listOf<Long?>(null) + s.accounts.keys,
                    emptyLabel = "accounts", supporting = "Pick a card to track a card promo.",
                    label = { id -> id?.let { s.accounts[it] } ?: "Any account" }) { id -> model.edit { copy(accountId = id) } }
                Text("Matching confirmed expenses count automatically. Link transfers explicitly; their fees are excluded. Transactions in review show separately until confirmed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Space.xs))
            }
            SettingsGroup {
                SettingsRow(when (s.period) {
                    TodoPeriod.DAILY -> "Repeat every day"
                    TodoPeriod.WEEKLY -> "Repeat every week"
                    TodoPeriod.MONTHLY -> "Repeat every month"
                }, if (s.repeats) "Starts fresh each ${periodNoun(s.period)}." else "Only for this ${periodNoun(s.period)}; it ends after.",
                    checked = s.repeats, onCheckedChange = { v -> model.edit { copy(repeats = v) } })
            }
            if (s.existing != null) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete mission") }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete this mission?") },
        text = { Text("It's removed from every list. Your transactions stay as they are.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            onClick = { confirmDelete = false; model.delete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

private fun periodNoun(period: TodoPeriod) = when (period) {
    TodoPeriod.DAILY -> "day"
    TodoPeriod.WEEKLY -> "week"
    TodoPeriod.MONTHLY -> "month"
}

@Composable
private fun LabeledChoice(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
fun NoteEditorScreen(model: NoteEditorModel) {
    ReadContent(model, Modifier.fillMaxSize()) { NoteEditorContent(model) }
}

@Composable
private fun NoteEditorContent(model: NoteEditorModel) {
    val s by model.state.collectAsState()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(s.error) { if (s.error != null) titleFocus.requestFocus() }
    if (!s.loaded) return
    StickyActionScaffold(actions = {
        Button(onClick = model::save, enabled = !s.saving, modifier = WideButton) { Text("Save note") }
    }, topBarAction = { TextButton(onClick = model::save, enabled = !s.saving) { Text("Save note") } }) { contentModifier ->
        Column(contentModifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.lg, vertical = Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            OutlinedTextField(s.title, { v -> model.edit { copy(title = v) } }, label = { Text("Title (optional)") }, singleLine = true,
                isError = s.error != null, supportingText = { Text(s.error ?: "${s.title.length}/$NOTE_TITLE_MAX") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(titleFocus))
            OutlinedTextField(s.body, { v -> model.edit { copy(body = v) } }, label = { Text("Note") }, minLines = 8,
                supportingText = { Text("${s.body.length}/${NOTE_BODY_MAX / 1000},000") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth())
            SettingsGroup {
                SettingsRow("Pin to the top", "Pinned notes come first on Home and in Notes.", checked = s.pinned,
                    onCheckedChange = { v -> model.edit { copy(pinned = v) } })
            }
            if (s.existing != null) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete note") }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete this note?") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            onClick = { confirmDelete = false; model.delete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

/** One card in the Home carousel. [key] keeps the selected card across recomposition and new data. */
internal class HomeCard(val key: String, val title: String, val content: @Composable () -> Unit)

/**
 * Today, This week, This month, Goals and Notes, as finite cards swiped sideways. A period or Notes card appears only
 * when it has something in it; with no to-dos or notes yet, a starter card offers to add them.
 */
internal fun homeCards(goals: (@Composable () -> Unit)?, planner: PlannerState?, model: PlannerModel?, animated: Boolean,
                       navigate: (String) -> Unit): List<HomeCard> = buildList {
    // Wait for planner data so a temporary Goals-only page does not become the initial selection.
    if (planner != null && !planner.loaded) return@buildList
    if (planner == null) {
        if (goals != null) add(HomeCard("goals", "Goals", goals))
        return@buildList
    }
    TodoPeriod.entries.forEach { period ->
        val rows = planner.of(period)
        if (rows.isNotEmpty()) add(HomeCard("todo:$period", period.title()) { HomePeriodCard(period, rows, planner, model, animated, navigate) })
    }
    if (goals != null) add(HomeCard("goals", "Goals", goals))
    if (planner.notes.isNotEmpty()) add(HomeCard("notes", "Notes") { HomeNotesCard(planner.notes, navigate) })
    if (planner.todos.isEmpty() && planner.notes.isEmpty()) add(HomeCard("planner-start", "Missions and notes") { HomePlannerStart(planner.ended.size, navigate) })
}

/** The Home carousel: one card visible with the next peeking in, a page indicator, and accessible next/previous actions. */
@Composable
internal fun HomeCarousel(cards: List<HomeCard>, modifier: Modifier = Modifier) {
    if (cards.isEmpty()) return
    var selectedKey by rememberSaveable { mutableStateOf(cards.first().key) }
    val initial = cards.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    val pager = rememberPagerState(initial) { cards.size }
    val scope = rememberCoroutineScope()
    // Not saved: after recreation a restored key may wait for its card, such as Goals loading after the planner.
    var keyShown by remember { mutableStateOf(false) }
    // Restore the logical key before observing pages; otherwise the restored index can overwrite the saved key.
    LaunchedEffect(cards.map { it.key }) {
        val index = cards.indexOfFirst { it.key == selectedKey }
        if (index >= 0) keyShown = true
        val target = if (index >= 0) index else pager.currentPage.coerceIn(0, cards.lastIndex)
        if (target != pager.currentPage) pager.scrollToPage(target)
        // Until that card first appears only a swipe replaces the key; once shown, a removed card falls back to its neighbour.
        snapshotFlow { pager.settledPage }.drop(if (keyShown) 0 else 1)
            .collect { page -> cards.getOrNull(page)?.let { selectedKey = it.key; keyShown = true } }
    }
    val current = pager.currentPage.coerceIn(0, cards.lastIndex)
    // Every card is composed and stretched to the tallest one's natural height, so swiping never reflows Home and each
    // card's footer lands in the same place. Natural heights come from intrinsics, which the stretch doesn't affect.
    val heights = remember { mutableStateMapOf<String, Int>() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        HorizontalPager(pager, Modifier.fillMaxWidth().animateContentSize()
            .semantics {
                stateDescription = "${cards[current].title}, card ${current + 1} of ${cards.size}"
                customActions = buildList {
                    if (current > 0) add(CustomAccessibilityAction("Previous card") { scope.launch { pager.animateScrollToPage(current - 1) }; true })
                    if (current < cards.lastIndex) add(CustomAccessibilityAction("Next card") { scope.launch { pager.animateScrollToPage(current + 1) }; true })
                }
            },
            contentPadding = if (cards.size > 1) PaddingValues(end = Space.xxl) else PaddingValues(0.dp), pageSpacing = Space.sm,
            beyondViewportPageCount = cards.lastIndex, verticalAlignment = Alignment.Top, key = { cards[it].key }) { page ->
            val card = cards[page]
            Layout({ Box(propagateMinConstraints = true) { card.content() } }) { measurables, constraints ->
                val content = measurables.single()
                val natural = content.minIntrinsicHeight(constraints.maxWidth)
                if (heights[card.key] != natural) heights[card.key] = natural
                val height = constraints.constrainHeight(maxOf(natural, cards.maxOf { heights[it.key] ?: 0 }))
                val placeable = content.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
        }
        if (cards.size > 1) Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.Center) {
            cards.indices.forEach { i ->
                Box(Modifier.padding(horizontal = 3.dp).size(if (i == current) 8.dp else 6.dp).background(
                    if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
            }
        }
    }
}

/**
 * The shared container of every Home carousel card: tonal surface, a heading row and the content, with [footer] held
 * to the bottom edge when the carousel stretches a shorter card to its neighbours' height.
 */
@Composable
internal fun HomeCardFrame(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null,
                           footer: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(Space.lg)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    action?.invoke()
                }
                content()
            }
            if (footer != null) {
                Spacer(Modifier.weight(1f))
                Box(Modifier.padding(top = Space.sm)) { footer() }
            }
        }
    }
}

@Composable
private fun HomePeriodCard(period: TodoPeriod, rows: List<TodoProgress>, s: PlannerState, model: PlannerModel?, animated: Boolean,
                           navigate: (String) -> Unit) {
    HomeCardFrame(period.title(), "${rows.count { it.done }} of ${rows.size} done", action = {
        TextButton(onClick = { navigate("planner") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("See all") }
    }, footer = {
        val more = rows.size - HOME_PLANNER_ROWS
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (more > 0) Text("$more more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            TextButton(onClick = { navigate("todo-edit/0?period=${period.name}") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add mission") }
        }
    }) {
        rows.take(HOME_PLANNER_ROWS).forEach { p ->
            key(p.todo.id) { HomeTodoRow(p, s, animated, model?.let { m -> { m.toggle(p) } }) { navigate("todo/${p.todo.id}") } }
        }
    }
}

/** A compact to-do row for Home: checkbox or progress, the title, one supporting line and the figure. */
@Composable
private fun HomeTodoRow(p: TodoProgress, s: PlannerState, animated: Boolean, toggle: (() -> Unit)?, open: () -> Unit) {
    val tracked = p.todo.kind != TodoKind.CHECK
    val fraction by animateFloatAsState(p.fraction, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (!tracked) Checkbox(checked = p.done, onCheckedChange = toggle?.let { { _ -> it() } }, enabled = toggle != null && !p.doneByTag,
            modifier = Modifier.semantics { contentDescription = p.todo.title })
        Column(Modifier.weight(1f).clickableWithLabel("Open mission", open).padding(vertical = Space.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(p.todo.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    color = if (p.done && !tracked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                p.figure()?.let { Text(it, style = MaterialTheme.typography.titleSmall.tabular()) }
            }
            Text(todoLine(p, s.categories, s.accounts, s.hideAmounts), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (tracked) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = Space.xs).height(4.dp),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {})
        }
    }
}

private fun Modifier.clickableWithLabel(label: String, onClick: () -> Unit) = clickable(onClickLabel = label, onClick = onClick)

@Composable
private fun HomeNotesCard(notes: List<Note>, navigate: (String) -> Unit) {
    HomeCardFrame("Notes", action = {
        TextButton(onClick = { navigate("planner?tab=notes") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("See all") }
    }, footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { navigate("note-edit/0") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add note") }
        }
    }) {
        notes.take(HOME_PLANNER_ROWS).forEach { note ->
            key(note.id) {
                Column(Modifier.fillMaxWidth().clickableWithLabel("Open note") { navigate("note-edit/${note.id}") }
                    .heightIn(min = 48.dp).padding(vertical = Space.xs), verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        if (note.pinned) Icon(painterResource(Res.drawable.symbol_push_pin_filled), "Pinned", Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Text(note.heading, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    note.preview().takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomePlannerStart(ended: Int, navigate: (String) -> Unit) {
    // Ended one-offs have no card of their own, so this is Home's only way back to them.
    HomeCardFrame("Missions and notes", action = if (ended == 0) null else { {
        TextButton(onClick = { navigate("planner") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("See all") }
    } }, footer = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            FilledTonalButton(onClick = { navigate("todo-edit/0") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add mission") }
            TextButton(onClick = { navigate("note-edit/0") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add note") }
        }
    }) {
        Text("Track purchases, card payments or other tasks. Confirmed expenses and explicitly linked transfers can complete your missions.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
