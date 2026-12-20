@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.balance
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.voice

/** One line under a goal's name: what it asks next, or why it is waiting. Amounts stay out while hidden. */
fun planLine(s: GoalStatus, hidden: Boolean): String = when (s.state) {
    GoalState.REACHED -> if (s.overMinor > 0 && !hidden) "Reached · ${money(s.overMinor)} over" else "Reached"
    GoalState.PAUSED -> "Paused"
    GoalState.NEEDS_SCHEDULE -> "Needs a pay schedule"
    GoalState.OVERDUE -> "Deadline passed · pick a new date"
    GoalState.ACTIVE -> {
        val unit = if (s.goal.cadence == GoalCadence.EVERY_PAYDAY) "payday" else "month"
        val ask = s.askMinor
        val head = if (hidden || ask == null) "Set aside each $unit" else "${money(ask)} per $unit"
        when (s.goal.plan) {
            GoalPlan.BY_DATE -> head + (s.goal.deadline?.let { " · by ${goalDateWords(it, s.today)}" }.orEmpty())
            GoalPlan.BY_CONTRIBUTION -> if (s.overCap) "Over $GOAL_MAX_YEARS years · try a bigger amount" else head + (s.finishOn?.let { " · done ${goalDateWords(it, s.today)}" }.orEmpty())
        }
    }
}

private fun goalDateWords(d: LocalDate, today: LocalDate) = shortDate(d) + if (d.year != today.year) " ${d.year}" else ""

/** Whole percent saved, rounded down and capped at the target: the figure the app shows. */
fun GoalStatus.goalPercent(): Int = (savedMinor.coerceAtMost(goal.targetMinor) * 100 / goal.targetMinor).toInt()

/** Goals in progress, reached, and archived, each with what it asks next and how far along it is. */
@Composable
fun GoalsScreen(model: GoalsModel, animated: Boolean) {
    val s by model.state.collectAsState()
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { MediumFlexibleTopAppBar(title = { Text("Goals") }, actions = { SettingsAction() }, scrollBehavior = scrollBehavior) },
        floatingActionButton = { AddTransactionFab("New goal", expanded = !listState.canScrollBackward) { model.navigate("goal-edit/0") } },
    ) { padding ->
        ReadContent(model, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                if (s.loaded && s.statuses.isEmpty()) {
                    NoGoals(model)
                } else if (s.loaded) LazyColumn(Modifier.widthIn(max = WideWidth).fillMaxSize().padding(horizontal = 16.dp), state = listState,
                    contentPadding = PaddingValues(top = 12.dp, bottom = FAB_CLEARANCE)) {
                    if (s.schedule == null) item { ScheduleBanner(model) }
                    if (s.byAccount.isNotEmpty()) item(key = "set-aside-by-account") { SetAsideByAccountCard(s.byAccount, s.accounts, s.hideAmounts) }
                    if (s.active.isNotEmpty()) {
                        item(key = "header:active") { SectionHeader("In progress") }
                        items(s.active, key = { "goal:${it.goal.id}" }) { st ->
                            GoalRow(model, st, s.hideAmounts, animated, if (animated) Modifier.animateItem() else Modifier) { model.navigate("goal/${st.goal.id}") }
                        }
                    }
                    if (s.reached.isNotEmpty()) {
                        item(key = "header:reached") { SectionHeader("Reached") }
                        items(s.reached, key = { "goal:${it.goal.id}" }) { st ->
                            GoalRow(model, st, s.hideAmounts, animated, if (animated) Modifier.animateItem() else Modifier) { model.navigate("goal/${st.goal.id}") }
                        }
                    }
                    if (s.archived.isNotEmpty()) {
                        item(key = "archived") {
                            TextButton(onClick = { showArchived = !showArchived }, modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp)) {
                                Text(if (showArchived) "Hide archived" else "Show archived (${s.archived.size})")
                            }
                        }
                        if (showArchived) items(s.archived, key = { "goal:${it.goal.id}" }) { st ->
                            GoalRow(model, st, s.hideAmounts, animated, if (animated) Modifier.animateItem() else Modifier) { model.navigate("goal/${st.goal.id}") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoGoals(model: GoalsModel) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(painterResource(Res.drawable.symbol_savings), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
        Text("Save up for something", style = MaterialTheme.typography.voice, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
        Text("Set a target and Notifly reminds you on payday.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Button(onClick = { model.navigate("goal-edit/0") }, modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp)) { Text("New goal") }
    }
}

@Composable
private fun ScheduleBanner(model: GoalsModel) {
    Card(Modifier.fillMaxWidth().padding(top = 12.dp), shape = MaterialTheme.shapes.medium, colors = brandCardColors()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Goals use your pay schedule", style = MaterialTheme.typography.titleMedium)
            Text("Paydays decide when to set money aside.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { model.navigate("pay-schedule") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Set pay schedule") }
        }
    }
}

/** What is set aside across goals, by the account each names. Labels only: no balance is read or compared. */
@Composable
private fun SetAsideByAccountCard(totals: List<SetAsideByAccount>, accounts: Map<Long, String>, hidden: Boolean) {
    val goals = totals.sumOf { it.goals }
    Card(Modifier.fillMaxWidth().padding(top = 12.dp), shape = MaterialTheme.shapes.medium, colors = brandCardColors()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)) {
            Text("Set aside by account", style = MaterialTheme.typography.titleMedium)
            Text(if (hidden) "Across ${goalCount(goals)}" else "${money(totals.sumOf { it.setAsideMinor })} across ${goalCount(goals)}",
                style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(top = 4.dp)) {
                totals.forEach { t ->
                    val name = t.accountId?.let { accounts[it] } ?: "No account named"
                    Fact("$name · ${goalCount(t.goals)}", money(t.setAsideMinor), true, hidden, stackValue = true)
                }
            }
            Text("Account names are labels. These amounts aren't account balances, and setting aside moves no money.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
    }
}

private fun goalCount(n: Int) = if (n == 1) "1 goal" else "$n goals"

@Composable
private fun GoalRow(model: GoalsModel, status: GoalStatus, hidden: Boolean, animated: Boolean, modifier: Modifier, open: () -> Unit) {
    val line = planLine(status, hidden)
    val percent = status.goalPercent()
    val animatedFraction by animateFloatAsState(status.fraction, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    val cover by remember(status.goal.id) { model.photo(status.goal.id) }.collectAsState(null)
    val thumbnail = rememberGoalPhoto(cover)
    ListItem(
        onClick = open,
        modifier = modifier.semantics { contentDescription = listOf(status.goal.name, "$percent%", line).joinToString(", ") },
        leadingContent = {
            if (thumbnail != null) Image(thumbnail, status.goal.name, Modifier.size(48.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
            else Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(Res.drawable.symbol_savings), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        content = { Text(status.goal.name, style = MaterialTheme.typography.titleMedium) },
        supportingContent = {
            Column {
                Text(line, style = MaterialTheme.typography.bodySmall,
                    color = if (status.state == GoalState.OVERDUE) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(progress = { animatedFraction }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
            }
        },
        trailingContent = { Text("$percent%", style = MaterialTheme.typography.titleMedium.tabular()) },
    )
}

/** One goal: what is set aside, the plan behind it, the actions that change it, and its history. */
@Composable
fun GoalDetailScreen(model: GoalsModel, s: GoalsState, id: Long, animated: Boolean) {
    ReadContent(model, Modifier.fillMaxSize()) { GoalDetailContent(model, s, id, animated) }
}

@Composable
private fun GoalDetailContent(model: GoalsModel, s: GoalsState, id: Long, animated: Boolean) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var taking by rememberSaveable { mutableStateOf(false) }
    var editingEntry by rememberSaveable { mutableStateOf<Long?>(null) }
    var removingEntry by rememberSaveable { mutableStateOf<Long?>(null) }
    val cover by remember(id) { model.photo(id) }.collectAsState(null)
    val photo = rememberGoalPhoto(cover)
    val read by model.readState.collectAsState()
    val status = s.status(id)
    if (status == null) {
        if (s.loaded && !read.failed) EmptyState("This goal is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            FilledTonalButton(onClick = { model.navigate("goals") }) { Text("Back to Goals") }
        }
        return
    }
    val goal = status.goal
    val hidden = s.hideAmounts
    val history = s.history(id)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp + LocalBottomNavigationClearance.current)) {
        photo?.let { item { GoalPhotoBanner(it, goal.name, Modifier.padding(bottom = 16.dp)) } }
        item { GoalHero(status, hidden, s.loaded, animated) }
        if (status.state == GoalState.OVERDUE) item {
            GoalNotice("Deadline passed", "Pick a new date to keep saving toward this goal.", "Pick a new date") { model.navigate("goal-edit/$id") }
        }
        if (status.state == GoalState.NEEDS_SCHEDULE) item {
            GoalNotice("Needs a pay schedule", "Paydays decide when to set money aside.", "Set pay schedule") { model.navigate("pay-schedule") }
        }
        if (status.state == GoalState.PAUSED) item {
            GoalNotice("Reminders paused", null, "Resume") { model.setPaused(goal, false) }
        }
        item {
            BoxWithConstraints(Modifier.padding(top = 16.dp)) {
                FlowRow(maxItemsInEachRow = if (maxWidth < (360 * LocalDensity.current.fontScale).dp) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { adding = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(painterResource(Res.drawable.symbol_add), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Set aside")
                    }
                    OutlinedButton(onClick = { taking = true }, enabled = status.savedMinor > 0, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(painterResource(Res.drawable.symbol_remove), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Take out")
                    }
                }
            }
        }
        item { GoalFacts(s, status) }
        item { SectionHeader("History") }
        if (history.isEmpty()) item {
            Text("Nothing set aside yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp))
        }
        items(history, key = { "entry:${it.id}" }) { entry ->
            EntryRow(entry, hidden, s.today) { editingEntry = entry.id }
        }
    }
    GoalMoneyDialogs(model, status, hidden, adding, taking) { adding = false; taking = false }
    // Looked up live, so an entry removed elsewhere closes the dialog instead of editing a stale row.
    history.find { it.id == editingEntry }?.let { entry ->
        AmountDialog(title = if (entry.kind == GoalEntryKind.SET_ASIDE) "Change set-aside" else "Change withdrawal",
            initial = amountText(entry.amountMinor), supporting = null, confirmLabel = "Save",
            extraAction = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = { editingEntry = null; removingEntry = entry.id }) { Text("Delete") } },
            onDismiss = { editingEntry = null }) { minor ->
            model.updateEntry(entry.copy(amountMinor = minor)); editingEntry = null
        }
    }
    history.find { it.id == removingEntry }?.let { entry ->
        AlertDialog(onDismissRequest = { removingEntry = null }, title = { Text("Remove this entry?") },
            text = { Text("It comes out of the history and the total.") },
            confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = { removingEntry = null; model.deleteEntry(entry) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removingEntry = null }) { Text("Cancel") } })
    }
}

/** The set-aside and take-out prompts, shared by goal detail and Home's quick actions. */
@Composable
private fun GoalMoneyDialogs(model: GoalsModel, status: GoalStatus, hidden: Boolean, adding: Boolean, taking: Boolean, close: () -> Unit) {
    val id = status.goal.id
    if (adding) AmountDialog(title = "Set aside", initial = if (hidden) "" else status.askMinor?.let { amountText(it) }.orEmpty(),
        supporting = "Counts toward this goal only. No money moves; if you moved it between accounts, record a transfer too.",
        confirmLabel = "Set aside", onDismiss = close) { minor ->
        model.setAside(id, minor); close()
    }
    if (taking) AmountDialog(title = "Take out", initial = "", supporting = if (hidden) "Up to the amount set aside" else "Up to ${money(status.savedMinor)}",
        confirmLabel = "Take out", max = status.savedMinor, onDismiss = close) { minor ->
        model.withdraw(id, minor); close()
    }
}

/**
 * Home's quick actions for one goal, as a grouped Material 3 Expressive menu anchored to the tapped row:
 * open it, move money, then change its plan. Archive and delete stay on the detail screen.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GoalQuickMenu(model: GoalsModel, status: GoalStatus, hidden: Boolean, expanded: Boolean, dismiss: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var taking by rememberSaveable { mutableStateOf(false) }
    // Keeps the model's state live on Home, so its snackbars follow the saved hide-amounts preference.
    model.state.collectAsState()
    val goal = status.goal
    val groups = listOf(
        listOf(GoalMenuAction("Open goal", Res.drawable.symbol_savings) { model.navigate("goal/${goal.id}") }),
        listOf(GoalMenuAction("Set aside", Res.drawable.symbol_add) { adding = true },
            GoalMenuAction("Take out", Res.drawable.symbol_remove, enabled = status.savedMinor > 0) { taking = true }),
        listOf(GoalMenuAction("Edit", Res.drawable.symbol_edit) { model.navigate("goal-edit/${goal.id}") },
            if (goal.paused) GoalMenuAction("Resume reminders", Res.drawable.symbol_play_arrow) { model.setPaused(goal, false) }
            else GoalMenuAction("Pause reminders", Res.drawable.symbol_pause) { model.setPaused(goal, true) }),
    )
    DropdownMenuPopup(expanded = expanded, onDismissRequest = dismiss) {
        groups.forEachIndexed { groupIndex, actions ->
            if (groupIndex > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(MenuDefaults.groupShape(groupIndex, groups.size)) {
                actions.forEachIndexed { index, action ->
                    DropdownMenuItem(onClick = { dismiss(); action.run() }, text = { Text(action.label) },
                        shape = MenuDefaults.itemShape(index, actions.size).shape, enabled = action.enabled,
                        leadingIcon = { Icon(painterResource(action.icon), null, Modifier.size(MenuDefaults.LeadingIconSize)) })
                }
            }
        }
    }
    GoalMoneyDialogs(model, status, hidden, adding, taking) { adding = false; taking = false }
}

private class GoalMenuAction(val label: String, val icon: org.jetbrains.compose.resources.DrawableResource, val enabled: Boolean = true, val run: () -> Unit)

/** Edit, pause reminders, archive, and delete, kept out of the way of the set-aside actions. */
@Composable
internal fun GoalDetailActions(model: GoalsModel, status: GoalStatus) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val goal = status.goal
    Box {
        IconTooltip("More options") { IconButton(onClick = { menu = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), "More options") } }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; model.navigate("goal-edit/${goal.id}") })
            DropdownMenuItem(text = { Text(if (goal.paused) "Resume reminders" else "Pause reminders") },
                onClick = { menu = false; model.setPaused(goal, !goal.paused) })
            DropdownMenuItem(text = { Text(if (goal.archivedAt == null) "Archive" else "Unarchive") },
                onClick = { menu = false; if (goal.archivedAt == null) model.archive(goal) else model.unarchive(goal) })
            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; confirmDelete = true })
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${goal.name}?") },
        text = { Text("Its set-asides and withdrawals are removed too.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            onClick = { confirmDelete = false; model.delete(goal) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

@Composable
private fun GoalHero(status: GoalStatus, hidden: Boolean, loaded: Boolean, animated: Boolean) {
    val goal = status.goal
    val animatedFraction by animateFloatAsState(status.fraction, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    val ask = status.askMinor
    val planned = status.plannedMinor
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Set aside", style = MaterialTheme.typography.labelLarge)
            AnimatedMoney(amount = status.savedMinor, hidden = hidden, key = "goal-saved:${goal.id}", ready = loaded,
                style = MaterialTheme.typography.balance,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = MaterialTheme.typography.balance.fontSize),
                modifier = Modifier.fillMaxWidth())
            Text("of ${money(goal.targetMinor)}", style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
            LinearProgressIndicator(progress = { animatedFraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).height(8.dp),
                color = MaterialTheme.colorScheme.primary, trackColor = LocalContentColor.current.copy(alpha = 0.16f))
            val line = planLine(status, hidden)
            if (status.state == GoalState.REACHED) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(20.dp), tint = MaterialTheme.accents.confirmed)
                Text(line, style = MaterialTheme.typography.bodyMedium)
            } else Text(line, style = MaterialTheme.typography.bodyMedium)
            if (status.behindPlan && !hidden && ask != null && planned != null) {
                Text("${money(ask - planned)} more than planned to stay on track", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
private fun GoalNotice(title: String, body: String?, action: String, onAction: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(top = 16.dp), shape = MaterialTheme.shapes.medium, colors = brandCardColors()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            body?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
}

@Composable
private fun GoalFacts(s: GoalsState, status: GoalStatus) {
    val goal = status.goal
    val hidden = s.hideAmounts
    Column(Modifier.padding(top = 16.dp)) {
        Fact("Target", money(goal.targetMinor), true, hidden)
        status.nextSetAside?.let { next ->
            val day = goalDateWords(next.on, s.today)
            Fact("Next set-aside", if (hidden) day else "${money(next.amountMinor)} on $day", false, hidden)
        }
        Fact("Plan", if (goal.plan == GoalPlan.BY_DATE) "By date" else "By amount", false, hidden)
        Fact("Cadence", if (goal.cadence == GoalCadence.EVERY_PAYDAY) "Every payday" else "First payday of the month", false, hidden)
        Fact("Remind on payday", if (goal.remind) "Yes" else "No", false, hidden)
        val history = s.history(goal.id)
        if (history.any { it.kind == GoalEntryKind.WITHDRAWAL }) {
            Fact("Total set aside", money(history.filter { it.kind == GoalEntryKind.SET_ASIDE }.sumOf { it.amountMinor }), true, hidden)
            Fact("Total taken out", money(history.filter { it.kind == GoalEntryKind.WITHDRAWAL }.sumOf { it.amountMinor }), true, hidden)
        }
        goal.accountId?.let { s.accounts[it] }?.let {
            Fact("Kept in", it, false, hidden)
            Text("A label only. This account's balance doesn't change this goal, and this goal doesn't change the balance.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun EntryRow(entry: GoalEntry, hidden: Boolean, today: LocalDate, open: () -> Unit) {
    val setAside = entry.kind == GoalEntryKind.SET_ASIDE
    ListItem(
        onClick = open,
        content = { Text(if (setAside) "Set aside" else "Taken out", style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(goalDateWords(entry.on, today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingContent = {
            Text((if (setAside) "+" else "−") + money(entry.amountMinor), style = MaterialTheme.typography.titleMedium.tabular(),
                color = if (setAside) MaterialTheme.accents.income else MaterialTheme.accents.expense, modifier = hiddenMoneyModifier(hidden))
        },
    )
}

/** Asks for a whole amount; confirm needs a value above zero and no more than [max] when one is given. */
@Composable
private fun AmountDialog(title: String, initial: String, supporting: String?, confirmLabel: String, max: Long? = null,
                         onDismiss: () -> Unit, extraAction: (@Composable () -> Unit)? = null, onConfirm: (Long) -> Unit) {
    var amount by rememberSaveable(initial) { mutableStateOf(initial) }
    val minor = parseAmountMinor(amount)
    val error = if (minor != null && max != null && minor > max) "Enter at most the amount set aside." else null
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            MoneyField(amount, { amount = it }, label = { Text("Amount") }, isError = error != null,
                supportingText = (error ?: supporting)?.let { { Text(it) } }, placeholder = { Text("0.00") }, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(onClick = { minor?.let(onConfirm) }, enabled = minor != null && error == null) { Text(confirmLabel) } },
        dismissButton = { Row { extraAction?.invoke(); TextButton(onClick = onDismiss) { Text("Cancel") } } })
}
