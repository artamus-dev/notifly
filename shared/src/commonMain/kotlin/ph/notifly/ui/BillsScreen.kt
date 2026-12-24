@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.ui.semantics.heading
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import kotlin.time.Instant

private val WideButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

private fun monthTitle(month: LocalDate) = month.month.name.lowercase().replaceFirstChar { it.uppercase() } + " " + month.year
private fun longMonth(month: Month) = month.name.lowercase().replaceFirstChar { it.uppercase() }
private fun weekday(date: LocalDate) = date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
private fun BillRepeat.label() = when (this) {
    BillRepeat.ONCE -> "One-time"; BillRepeat.WEEKLY -> "Weekly"; BillRepeat.MONTHLY -> "Monthly"; BillRepeat.YEARLY -> "Yearly"
    BillRepeat.BIWEEKLY -> "Biweekly"; BillRepeat.LAST_WEEKDAY -> "Last weekday of the month"
    BillRepeat.LAST_BUSINESS_DAY -> "Last business day"; BillRepeat.STATEMENT -> "After each statement"
}
private fun longWeekday(date: LocalDate) = date.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }

/** The repeat choice as the editor names it; the last-weekday rule takes its weekday from [due]. */
private fun BillRepeat.choiceLabel(due: LocalDate) = when (this) {
    BillRepeat.ONCE -> "Once"
    BillRepeat.LAST_WEEKDAY -> "Last ${longWeekday(due)} of the month"
    else -> label()
}

/** How a bill repeats, in a row's supporting line. */
internal fun Bill.scheduleLabel() = when (repeat) {
    BillRepeat.LAST_WEEKDAY -> "Last ${longWeekday(startsOn)} monthly"
    BillRepeat.STATEMENT -> "$daysAfterStatement ${if (daysAfterStatement == 1) "day" else "days"} after statement"
    else -> repeat.label()
}

/** A billing window as "Mar 1–10", or "Feb 25–Mar 6" across months; a single date when [start] is [end]. */
fun billWindowText(start: LocalDate, end: LocalDate): String = when {
    start == end -> shortDate(end)
    start.month == end.month && start.year == end.year -> "${shortDate(start)}–${end.day}"
    else -> "${shortDate(start)}–${shortDate(end)}"
}

private data class ScheduleFieldErrors(val date: String?, val statementDay: String?, val daysAfter: String?, val window: String?)

/** Puts [BillEditorState.scheduleError] on the field it is about; an error no field explains belongs to the date. */
private fun BillEditorState.scheduleFieldErrors(): ScheduleFieldErrors {
    val error = scheduleError ?: return ScheduleFieldErrors(null, null, null, null)
    val statement = repeat == BillRepeat.STATEMENT
    return when {
        statement && (statementDay.trim().toIntOrNull() ?: 0) !in 1..31 -> ScheduleFieldErrors(null, error, null, null)
        statement && (daysAfter.trim().toIntOrNull() ?: 0) !in 1..MAX_DAYS_AFTER_STATEMENT -> ScheduleFieldErrors(null, null, error, null)
        (windowDays.trim().ifEmpty { "0" }.toIntOrNull() ?: -1) !in (0..maxWindowDays(repeat)) -> ScheduleFieldErrors(null, null, null, error)
        else -> ScheduleFieldErrors(error, null, null, null)
    }
}

/** The editor's repeat choices, shortest cycle first. */
private val repeatChoices = listOf(BillRepeat.ONCE, BillRepeat.WEEKLY, BillRepeat.BIWEEKLY, BillRepeat.MONTHLY,
    BillRepeat.LAST_WEEKDAY, BillRepeat.LAST_BUSINESS_DAY, BillRepeat.STATEMENT, BillRepeat.YEARLY)
internal fun daysBetween(from: LocalDate, to: LocalDate) = (to.toEpochDays() - from.toEpochDays()).toInt()

/** Describes the due date relative to [today] in calendar days, including overdue dates. */
internal fun dueWords(due: LocalDate, today: LocalDate): String = dueWords(daysBetween(today, due))

private fun dueWords(d: Int): String = when (d) {
    0 -> "Due today"
    1 -> "Due tomorrow"
    in 2..Int.MAX_VALUE -> "Due in $d days"
    -1 -> "Overdue by 1 day"
    else -> "Overdue by ${-d} days"
}

/**
 * Shows upcoming and calendar bills, review actions, and payment choices. Adding from the calendar
 * prefills the selected date; enabling reminders requests notification permission when needed.
 */
@Composable
fun BillsScreen(model: BillsModel, appLabels: Map<String, String> = emptyMap(), snackbar: SnackbarHostState? = null,
                demo: Boolean = false, notificationsAllowed: Boolean = true, requestNotifications: () -> Unit = {}) {
    val s by model.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var payingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var payingDueOn by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedDay = selected?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: s.today
    val listState = rememberLazyListState()
    val paying = payingId?.let { id -> s.bills.find { it.id == id }?.let { b ->
        (payingDueOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: b.nextDue)?.let { BillDue(b, it) }
    } }
    val openPaySheet: (BillDue) -> Unit = { due -> payingId = due.bill.id; payingDueOn = due.dueOn.toString() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { TopAppBar(title = { Text("Bills", Modifier.semantics { heading() }) }, subtitle = { if (demo) Text("Demo") },
            actions = { UndoAction(); SettingsAction() }, scrollBehavior = scrollBehavior) },
        snackbarHost = { if (snackbar != null) AppSnackbarHost(snackbar) },
        floatingActionButton = {
            AddTransactionFab("Add bill", expanded = LocalBottomNavigationClearance.current == 0.dp && (tab == 1 || !listState.canScrollBackward)) {
                model.navigate(if (tab == 1) "bill/0?due=$selectedDay" else "bill/0")
            }
        },
    ) { padding ->
        ReadContent(model, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
              if (maxWidth >= WideWidth) Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { UpcomingTab(model, s, appLabels, listState, notificationsAllowed, requestNotifications, openPaySheet) }
                VerticalDivider()
                Box(Modifier.weight(1f)) { CalendarTab(model, s, appLabels, selectedDay, { selected = it.toString() }, openPaySheet) }
              } else Column(Modifier.fillMaxSize()) {
                PrimaryTabRow(selectedTabIndex = tab) {
                    listOf("Upcoming", "Calendar").forEachIndexed { i, title ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                    }
                }
                Crossfade(tab, label = "bills-tab") { current ->
                    if (current == 0) UpcomingTab(model, s, appLabels, listState, notificationsAllowed, requestNotifications, openPaySheet)
                    else CalendarTab(model, s, appLabels, selectedDay, { selected = it.toString() }, openPaySheet)
                }
            }
            }
        }
    }
    paying?.let { due -> PaySheet(model, s, due, onDismiss = { payingId = null; payingDueOn = null }) }
}

@Composable
private fun UpcomingTab(model: BillsModel, s: BillsState, appLabels: Map<String, String>, listState: androidx.compose.foundation.lazy.LazyListState,
                        notificationsAllowed: Boolean, requestNotifications: () -> Unit, pay: (BillDue) -> Unit) {
    val active = s.duePayments
    val showPrompt = s.reminderDays == null && !s.promptDismissed && active.isNotEmpty()
    if (!s.loaded) return
    var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
    StatementDraftReview(s, model, appLabels, reviewing) { reviewing = null }
    if (active.isEmpty() && s.detected.isEmpty() && s.statementDrafts.isEmpty() && s.setAsides.isEmpty() && s.suggestions.isEmpty() && s.priceChanges.isEmpty()) {
        EmptyState("Nothing due.", "Add a bill, or let Notifly spot due notices from your allowed apps.", Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), state = listState, contentPadding = PaddingValues(top = 12.dp, bottom = FAB_CLEARANCE)) {
        if (showPrompt) item {
            Card(Modifier.padding(bottom = 16.dp).fillMaxWidth(), colors = brandCardColors()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Get reminded before bills are due", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (!notificationsAllowed) requestNotifications(); model.turnOnReminders() }) { Text("Turn on") }
                        TextButton(onClick = model::dismissPrompt) { Text("Not now") }
                    }
                }
            }
        }
        if (active.isNotEmpty()) item { SummaryCard(s) }
        if (s.detected.isNotEmpty() || s.statementDrafts.isNotEmpty()) {
            item { SectionHeader("Detected · Needs review") }
            statementDraftRows(s, appLabels) { reviewing = it }
            items(s.detected.size, key = { "detected:" + s.detected[it].id }) { i ->
                DetectedRow(s.detected[i], appLabels, s.hideAmounts, model)
            }
        }
        if (s.suggestions.isNotEmpty()) {
            item { SectionHeader("Suggested recurring") }
            items(s.suggestions.size, key = { "suggested:" + s.suggestions[it].key }) { i -> SuggestionRow(s.suggestions[i], s.hideAmounts, model) }
        }
        if (s.priceChanges.isNotEmpty()) {
            item { SectionHeader("Charge changed") }
            items(s.priceChanges.size, key = { "price:" + s.priceChanges[it].key }) { i -> PriceChangeRow(s.priceChanges[i], s.hideAmounts, model) }
        }
        listOf("Overdue" to s.groups.overdue, "This week" to s.groups.thisWeek, "Later" to s.groups.later).forEach { (title, rows) ->
            if (rows.isNotEmpty()) {
                item { SectionHeader(title) }
                items(rows.size, key = { i -> when (val p = rows[i]) {
                    is BillDuePayment -> "bill:${p.bill.id}"
                    is InstallmentDuePayment -> "debt:${p.status.debt.id}"
                    is CardDuePayment -> "card:${p.account.id}"
                } }) { i -> DuePaymentRow(rows[i], s, model, pay) }
            }
        }
        if (s.setAsides.isNotEmpty()) {
            item { SectionHeader("Planned set-asides") }
            items(s.setAsides.size, key = { "setaside:" + s.setAsides[it].goal.id }) { i ->
                val a = s.setAsides[i]
                val words = dueWords(a.on, s.today)
                ListItem(
                    onClick = { model.navigate("goal/${a.goal.id}") },
                    modifier = Modifier.semantics {
                        contentDescription = listOfNotNull(a.goal.name, "optional set-aside", if (s.hideAmounts) null else money(a.amountMinor), words).joinToString(", ")
                    },
                    leadingContent = { DateStamp(a.on) },
                    supportingContent = { Text("Optional · $words", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingContent = {
                        Text(money(a.amountMinor), style = MaterialTheme.typography.titleMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(s.hideAmounts))
                    },
                    content = { Text(a.goal.name, style = MaterialTheme.typography.titleMedium) },
                )
            }
        }
    }
}

@Composable
private fun DuePaymentRow(p: DuePayment, s: BillsState, model: BillsModel, pay: (BillDue) -> Unit) {
    val late = p.overdue(s.today)
    when (p) {
        is BillDuePayment -> BillRow(p.name, p.amountMinor, p.dueOn, s.today, p.bill.repeat, s.hideAmounts,
            open = { model.navigate("bill/${p.bill.id}") }, pay = { pay(BillDue(p.bill, p.dueOn)) },
            detail = (if (p.chargedToCard) "Charged to card · " else "") + p.bill.scheduleLabel(), late = late, uncounted = p.chargedToCard,
            windowStart = p.bill.windowStart(p.dueOn))
        is InstallmentDuePayment -> {
            val count = p.status.debt.installmentCount
            BillRow(p.name, p.amountMinor, p.dueOn, s.today, BillRepeat.MONTHLY, s.hideAmounts,
                open = { model.navigate("debt/${p.status.debt.id}") }, pay = { model.navigate("pay-debt/${p.status.debt.id}") },
                payLabel = "Record ${p.name} payment",
                detail = "Installment ${p.due.index + 1}" + (count?.let { " of $it" } ?: ""), late = late)
        }
        is CardDuePayment -> {
            val target = p.payRoute
            BillRow(p.name, p.amountMinor, p.dueOn, s.today, BillRepeat.MONTHLY, s.hideAmounts,
                open = { model.navigate(target) }, pay = { model.navigate(target) }, payLabel = "Pay ${p.name}",
                detail = if (p.statement != null) "Card statement · still due" else "Card · owed", late = late)
        }
    }
}

@Composable
private fun SummaryCard(s: BillsState) {
    val sum = s.dueSummary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = brandCardColors()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Due in the next 30 days", style = MaterialTheme.typography.labelLarge)
            if (s.duePayments.any { it is BillDuePayment && it.chargedToCard })
                Text("Charged-to-card bills are paid through the card.", style = MaterialTheme.typography.bodySmall, color = muted)
            Text(splitMoney(sum.dueSoonMinor, LocalContentColor.current.copy(alpha = 0.55f)),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
                modifier = hiddenMoneyModifier(s.hideAmounts))
            val next = sum.next?.let { " · next ${it.name} ${shortDate(it.dueOn)}" }.orEmpty()
            Text("${sum.dueSoonCount} ${if (sum.dueSoonCount == 1) "payment" else "payments"}$next", style = MaterialTheme.typography.bodySmall, color = muted)
            if (sum.overdueCount > 0) Row {
                Text(money(sum.overdueMinor), style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.tertiary,
                    modifier = hiddenMoneyModifier(s.hideAmounts))
                Text(" overdue", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
private fun DateStamp(date: LocalDate) {
    Column(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(date.month.name.take(3).uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(date.day.toString(), style = MaterialTheme.typography.titleMedium.tabular())
    }
}

/** One bill occurrence. [pay] shows the ring button; [paidText] marks the row paid instead. */
@Composable
private fun BillRow(name: String, amountMinor: Long, due: LocalDate, today: LocalDate, repeat: BillRepeat, hidden: Boolean,
                    open: () -> Unit, pay: (() -> Unit)? = null, paidText: String? = null, payLabel: String = "Mark $name paid",
                    detail: String = repeat.label(), late: Boolean = due < today, uncounted: Boolean = false, carried: Boolean = false,
                    windowStart: LocalDate = due) {
    val overdue = paidText == null && late
    // A billing window names its range rather than a single made-up date until it has passed.
    val words = paidText ?: if (windowStart < due && !late) "Due ${billWindowText(windowStart, due)}" else dueWords(due, today)
    ListItem(
        onClick = open,
        modifier = Modifier.semantics {
            contentDescription = listOfNotNull(name, if (hidden) null else money(amountMinor), words,
                if (uncounted) "charged to card, not in total" else null).joinToString(", ")
        },
        leadingContent = { DateStamp(due) },
        supportingContent = {
            Text(if (paidText != null) words else detail + " · " + words, style = MaterialTheme.typography.bodySmall,
                color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (paidText == null) Text(money(amountMinor), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden),
                    color = if (uncounted) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
                if (pay != null) IconTooltip(payLabel) {
                    IconButton(onClick = pay, modifier = Modifier.size(48.dp).semantics { contentDescription = payLabel }) { StatusMark(confirmed = false) }
                } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (!carried) StatusMark(confirmed = true) }
            }
        },
        content = { Text(name, style = MaterialTheme.typography.titleMedium) },
    )
}

@Composable
private fun DetectedRow(bill: Bill, appLabels: Map<String, String>, hidden: Boolean, model: BillsModel) {
    val source = bill.sourceApp?.let { appLabels[it] ?: it } ?: "Notifly"
    val unverifiedSource = bill.sourceApp?.let { it in LocalUnverifiedMessagingPackages.current } == true
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        when (value) {
            SwipeToDismissBoxValue.StartToEnd -> { model.confirm(bill); true }
            SwipeToDismissBoxValue.EndToStart -> { model.dismiss(bill); true }
            SwipeToDismissBoxValue.Settled -> false
        }
    }, positionalThreshold = { it * SWIPE_THRESHOLD })
    // Undo restores the same id, and the list restores swipe state by key, so it would return dismissed.
    LaunchedEffect(bill) { if (state.currentValue != SwipeToDismissBoxValue.Settled) state.reset() }
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction("Confirm ${bill.name} bill") { model.confirm(bill); true },
                CustomAccessibilityAction("Dismiss ${bill.name} bill") { model.dismiss(bill); true },
            )
        },
        backgroundContent = { SwipeActionBackground(state) },
    ) {
        ListItem(
            onClick = { model.navigate("bill/${bill.id}") },
            leadingContent = { AppIcon(bill.sourceApp, source) },
            supportingContent = { Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                if (unverifiedSource) UnverifiedSourceBadge()
                Text("From $source · Needs review", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            } },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(money(bill.amountMinor), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    IconTooltip("Confirm ${bill.name} bill") {
                        IconButton(onClick = { model.confirm(bill) }, modifier = Modifier.size(48.dp).semantics { contentDescription = "Confirm ${bill.name} bill" }) {
                            StatusMark(confirmed = false)
                        }
                    }
                }
            },
            content = { Text(bill.name, style = MaterialTheme.typography.titleMedium) },
        )
    }
}

/** A repeating charge found in confirmed expenses. Nothing is scheduled until Approve; dates and amount spread are shown as found. */
@Composable
private fun SuggestionRow(found: RecurringSuggestion, hidden: Boolean, model: BillsModel) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val amount = if (found.amountVaries) "${money(found.lowMinor)}–${money(found.highMinor)}" else money(found.amountMinor)
    val schedule = found.repeat.label() + " · next " + found.nextDates.joinToString(", ") { shortDate(it) }
    val uncertainty = listOfNotNull(if (found.amountVaries) "Amount varies" else null, if (found.datesVary) "Dates vary" else null)
        .joinToString(" · ").ifEmpty { null }
    ListItem(
        modifier = Modifier.semantics {
            contentDescription = listOfNotNull("Suggested ${found.repeat.label().lowercase()} bill", found.name, if (hidden) null else amount,
                "from ${found.charges} charges", uncertainty).joinToString(", ")
        },
        leadingContent = { DateStamp(found.nextDates.first()) },
        supportingContent = {
            Column {
                Text(schedule, style = MaterialTheme.typography.bodySmall, color = secondary)
                Text("From ${found.charges} confirmed charges" + (uncertainty?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall,
                    color = if (uncertainty == null) secondary else MaterialTheme.colorScheme.tertiary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { model.approve(found) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add bill") }
                    TextButton(onClick = { model.dismissSuggestion(found.key) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Dismiss") }
                }
            }
        },
        trailingContent = { Text(amount, style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden)) },
        content = { Text(found.name, style = MaterialTheme.typography.titleMedium) },
    )
}

/** The latest charge of a confirmed recurring bill differs from its amount. The bill changes only on Update bill. */
@Composable
private fun PriceChangeRow(change: PriceChange, hidden: Boolean, model: BillsModel) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    ListItem(
        modifier = Modifier.semantics {
            contentDescription = listOfNotNull("${change.bill.name} charge changed", if (hidden) null else "charged ${money(change.chargedMinor)}, bill says ${money(change.bill.amountMinor)}").joinToString(", ")
        },
        supportingContent = {
            Column {
                Row {
                    Text("Charged ", style = MaterialTheme.typography.bodySmall, color = secondary)
                    Text(money(change.chargedMinor), style = MaterialTheme.typography.bodySmall, color = secondary, modifier = hiddenMoneyModifier(hidden))
                    Text(" on ${shortDate(change.chargedOn)} · bill says ", style = MaterialTheme.typography.bodySmall, color = secondary)
                    Text(money(change.bill.amountMinor), style = MaterialTheme.typography.bodySmall, color = secondary, modifier = hiddenMoneyModifier(hidden))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { model.updateAmount(change) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Update bill") }
                    TextButton(onClick = { model.dismissSuggestion(change.key) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Keep amount") }
                }
            }
        },
        content = { Text(change.bill.name, style = MaterialTheme.typography.titleMedium) },
    )
}

/** Shows months from 12 before through 24 after the current month, with totals and the selected day's occurrences. */
@Composable
private fun CalendarTab(model: BillsModel, s: BillsState, appLabels: Map<String, String>, selected: LocalDate,
                        select: (LocalDate) -> Unit, pay: (BillDue) -> Unit) {
    val firstOfToday = LocalDate(s.today.year, s.today.month, 1)
    val pager = rememberPagerState(initialPage = 12) { 37 }
    val scope = rememberCoroutineScope()
    fun monthAt(page: Int) = firstOfToday.plus(page - 12, DateTimeUnit.MONTH)
    val month = monthAt(pager.currentPage)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(monthTitle(month), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (pager.currentPage != 12) TextButton(onClick = { scope.launch { pager.animateScrollToPage(12) }; select(s.today) }) { Text("Today") }
            IconTooltip("Previous month") { IconButton(onClick = { scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) } }) {
                Icon(painterResource(Res.drawable.symbol_chevron_left), "Previous month", modifier = mirroredIconModifier()) } }
            IconTooltip("Next month") { IconButton(onClick = { scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(36)) } }) {
                Icon(painterResource(Res.drawable.symbol_chevron_right), "Next month", modifier = mirroredIconModifier()) } }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalPager(pager, Modifier.fillMaxWidth()) { page -> MonthGrid(monthAt(page), s, selected, select) }
        val monthStart = month
        val monthEnd = monthStart.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        val totals = remember(s, monthStart, monthEnd) { s.calendar(monthStart, monthEnd).totals() }
        Row(Modifier.padding(top = 8.dp).then(hiddenMoneyModifier(s.hideAmounts))) {
            Text("${money(totals.dueMinor)} due · ${money(totals.paidMinor)} paid", style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionHeader("${weekday(selected)}, ${shortDate(selected)}")
        val dayRows = remember(s, selected) { s.calendar(selected, selected) }
        if (dayRows.isEmpty()) {
            Text("Nothing due on ${shortDate(selected)}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp))
            TextButton(onClick = { model.navigate("bill/0?due=$selected") }) { Text("Add bill on this day") }
        } else dayRows.forEach { due ->
            val id = when (val p = due.payment) {
                is BillDuePayment -> "bill:${p.bill.id}"
                is InstallmentDuePayment -> "debt:${p.status.debt.id}:${p.due.index}"
                is CardDuePayment -> "card:${p.account.id}"
            }
            key(id, due.payment.dueOn) { CalendarDueRow(due, s, appLabels, model, pay) }
        }
        Spacer(Modifier.height(FAB_CLEARANCE))
    }
}

@Composable
private fun CalendarDueRow(due: CalendarDue, s: BillsState, appLabels: Map<String, String>, model: BillsModel, pay: (BillDue) -> Unit) {
    val p = due.payment
    val late = !due.paid && !due.carried && p.overdue(s.today)
    when (p) {
        is BillDuePayment -> {
            val occ = due.billOccurrence
            val tx = occ?.payment?.transactionId?.let { id -> s.transactions.find { it.id == id } }
            val paidText = if (due.paid) listOfNotNull("Paid", tx?.let { appLabels[it.sourceApp] ?: s.accountNames[it.accountId] },
                tx?.let { if (s.hideAmounts) null else "−" + money(it.amountMinor) }).joinToString(" · ") else null
            BillRow(p.name, p.amountMinor, p.dueOn, s.today, p.bill.repeat, s.hideAmounts,
                open = { model.navigate("bill/${p.bill.id}") },
                pay = if (due.paid) null else { { pay(BillDue(p.bill, p.dueOn)) } }, paidText = paidText,
                detail = (if (p.chargedToCard) "Charged to card · " else "") + p.bill.scheduleLabel(), late = late, uncounted = p.chargedToCard,
            windowStart = p.bill.windowStart(p.dueOn))
        }
        is InstallmentDuePayment -> {
            val debt = p.status.debt
            BillRow(p.name, p.amountMinor, p.dueOn, s.today, BillRepeat.MONTHLY, s.hideAmounts,
                open = { model.navigate("debt/${debt.id}") }, pay = if (due.paid) null else { { model.navigate("pay-debt/${debt.id}") } },
                paidText = if (due.paid) "Paid" else null, payLabel = "Record ${p.name} payment",
                detail = "Installment ${p.due.index + 1}" + (debt.installmentCount?.let { " of $it" } ?: ""), late = late)
        }
        is CardDuePayment -> {
            val target = p.payRoute
            val settled = due.paid || due.carried
            BillRow(p.name, p.amountMinor, p.dueOn, s.today, BillRepeat.MONTHLY, s.hideAmounts,
                open = { model.navigate(target) }, pay = if (settled) null else { { model.navigate(target) } },
                paidText = if (due.carried) "Carried to next statement" else if (due.paid) "Paid" else null, payLabel = "Pay ${p.name}",
                detail = if (p.statement != null) "Card statement" else "Card · owed", late = late, carried = due.carried)
        }
    }
}

/** Shows six Sunday-first weeks starting with the week containing [month], which must be the first day of a month. */
@Composable
private fun MonthGrid(month: LocalDate, s: BillsState, selected: LocalDate, select: (LocalDate) -> Unit) {
    val offset = month.dayOfWeek.isoDayNumber % 7
    val gridStart = month.minus(offset, DateTimeUnit.DAY)
    val rows = remember(s, gridStart) {
        s.calendar(gridStart, gridStart.plus(41, DateTimeUnit.DAY)).groupBy { it.payment.dueOn }
    }
    Column(Modifier.fillMaxWidth()) {
        repeat(6) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { col ->
                    val date = gridStart.plus(week * 7 + col, DateTimeUnit.DAY)
                    DayCell(date, date.month == month.month, date == s.today, date == selected, rows[date].orEmpty(), Modifier.weight(1f)) { select(date) }
                }
            }
        }
    }
}

@Composable
private fun DayCell(date: LocalDate, inMonth: Boolean, today: Boolean, selected: Boolean, all: List<CalendarDue>, modifier: Modifier, onClick: () -> Unit) {
    val items = all.filter { !it.carried }
    val unpaid = items.count { !it.paid }
    val paid = items.count { it.paid }
    val description = buildString {
        append("${longMonth(date.month)} ${date.day}, ${date.year}")
        if (unpaid > 0) append(", $unpaid ${if (unpaid == 1) "payment" else "payments"} due")
        if (paid > 0) append(", $paid ${if (paid == 1) "payment" else "payments"} paid")
    }
    val scheme = MaterialTheme.colorScheme
    Column(modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick).semantics { contentDescription = description; this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(28.dp).background(if (selected) scheme.primaryContainer else scheme.surface, CircleShape), contentAlignment = Alignment.Center) {
            Text(date.day.toString(), style = MaterialTheme.typography.bodyMedium.tabular(),
                color = when { today -> scheme.primary; inMonth -> scheme.onSurface; else -> scheme.onSurface.copy(alpha = 0.38f) },
                fontWeight = if (today) FontWeight.SemiBold else null)
        }
        Row(Modifier.height(10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            items.sortedBy { it.paid }.take(3).forEach { occ ->
                if (occ.paid) Box(Modifier.size(7.dp).background(MaterialTheme.accents.confirmed, CircleShape))
                else Box(Modifier.size(7.dp).border(1.5.dp, scheme.tertiary, CircleShape))
            }
            if (items.size > 3) Text("+${items.size - 3}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** The pay sheet over Home for one bill occurrence; nothing shows until [model] has loaded the bill. */
@Composable
internal fun HomePaySheet(model: BillsModel, billId: Long, due: LocalDate, onDismiss: () -> Unit) {
    val s by model.state.collectAsState()
    val bill = s.bills.find { it.id == billId } ?: return
    PaySheet(model, s, BillDue(bill, due), onDismiss)
}

/** Offers ranked payment suggestions, searchable expense history, recording a new payment, and skipping. */
@Composable
private fun PaySheet(model: BillsModel, s: BillsState, due: BillDue, onDismiss: () -> Unit) {
    val bill = due.bill
    val candidates = remember(s.transactions, s.payments, bill, due.dueOn) { paymentCandidates(bill, due.dueOn, s.transactions, s.payments) }
    val history = remember(s.transactions, s.payments) { billPaymentHistory(s.transactions, s.payments) }
    var findAnother by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(findAnother) { if (findAnother) listState.scrollToItem(0) }
    val payable = s.accounts.payable()
    var accountId by rememberSaveable(bill.id, due.dueOn) { mutableStateOf(bill.accountId?.takeIf { id -> payable.any { it.id == id } }) }
    var date by rememberSaveable(bill.id, due.dueOn) { mutableStateOf(s.today.toString()) }
    var noAccount by rememberSaveable(bill.id, due.dueOn) { mutableStateOf(false) }
    var failure by rememberSaveable(bill.id, due.dueOn) { mutableStateOf<String?>(null) }
    val recording by model.recording.collectAsState()
    val chooseAccount = stringResource(Res.string.pay_choose_account)
    // Recording over a matching payment could count it twice, so it is only the main action when there is none.
    val secondaryRecord = findAnother || candidates.isNotEmpty()
    val record: () -> Unit = record@{
        failure = null
        val account = accountId?.takeIf { id -> payable.any { it.id == id } }
        if (account == null) { noAccount = true; return@record }
        model.record(bill.id, due.dueOn, account, LocalDate.parse(date)) { error -> if (error == null) onDismiss() else failure = error }
    }
    val recordPayment: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AccountPicker(stringResource(Res.string.account), accountId, payable, error = chooseAccount.takeIf { noAccount }) {
                accountId = it; noAccount = false; failure = null
            }
            DateTimeFields(date, time = null, onDate = { date = it; failure = null }, onTime = {})
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (secondaryRecord) FilledTonalButton(onClick = record, enabled = !recording, modifier = WideButton) { Text(stringResource(Res.string.pay_record)) }
            else Button(onClick = record, enabled = !recording, modifier = WideButton) { Text(stringResource(Res.string.pay_record)) }
            TextButton(onClick = { model.navigate("pay-bill/${bill.id}?due=${due.dueOn}"); onDismiss() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(Res.string.pay_change_details)) }
        }
    }
    val needle = query.trim()
    val localDate = rememberLocalShortDate()
    val matchingHistory = remember(history, needle, s.accountNames, localDate) {
        val matches = transactionSearch(needle, s.accountNames)
        history.filter { t -> matches(t) ||
            localDate(t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date).contains(needle, ignoreCase = true) }
    }
    // Fully expanded, so Record payment is one tap away rather than below a half-height sheet.
    FoldAwareBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(state = listState, modifier = Modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(stringResource(Res.string.pay_title, bill.name), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.pay_subtitle, money(bill.amountMinor), localDate(due.dueOn)), style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(s.hideAmounts))
            }
            if (!findAnother && candidates.isNotEmpty()) {
                item { SectionHeader(stringResource(Res.string.pay_matching)) }
                items(candidates, key = { "suggested:${it.id}" }) { t -> BillPaymentCandidate(t, s, bill, due, model, onDismiss) }
            }
            if (!findAnother && candidates.isEmpty()) {
                item { Text(stringResource(Res.string.pay_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item(key = "record") { recordPayment() }
            }
            if (!findAnother) item {
                TextButton(onClick = { findAnother = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.pay_find_another)) }
            } else {
                item {
                    SectionHeader(stringResource(Res.string.pay_unlinked), topPadding = 12.dp)
                    OutlinedTextField(query, { query = it }, label = { Text(stringResource(Res.string.pay_search)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), leadingIcon = { Icon(painterResource(Res.drawable.symbol_search), null) })
                }
                if (matchingHistory.isEmpty()) item {
                    Text(stringResource(if (history.isEmpty()) Res.string.pay_no_history else Res.string.pay_no_match),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp))
                }
                items(matchingHistory, key = { "history:${it.id}" }) { t -> BillPaymentCandidate(t, s, bill, due, model, onDismiss) }
            }
            if (secondaryRecord) item(key = "record") { recordPayment() }
            item {
                if (bill.repeat != BillRepeat.ONCE) TextButton(onClick = { model.skip(bill, due.dueOn); onDismiss() }, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.pay_skip)) }
            }
        }
    }
}

@Composable
private fun BillPaymentCandidate(t: Transaction, s: BillsState, bill: Bill, due: BillDue, model: BillsModel, onDismiss: () -> Unit) {
    val review = t.status == TransactionStatus.NEEDS_REVIEW
    val date = rememberLocalShortDate()(t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    val reviewLabel = stringResource(Res.string.needs_review)
    ListItem(
        leadingContent = { StatusMark(confirmed = !review) },
        supportingContent = { Text(listOfNotNull(date, s.accountNames[t.accountId], if (review) reviewLabel else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall) },
        trailingContent = { TextButton(onClick = { model.link(bill, due.dueOn, t); onDismiss() }) { Text(stringResource(if (review) Res.string.pay_confirm_link else Res.string.pay_link)) } },
        content = { Column {
            Text(t.title, style = MaterialTheme.typography.titleMedium)
            Text("−" + money(t.amountMinor), style = MaterialTheme.typography.bodySmall.tabular(), modifier = hiddenMoneyModifier(s.hideAmounts))
        } },
    )
}

/**
 * Edits bill details and offers confirmation for detected bills; other existing bills can be deleted.
 * The date picker reads and writes UTC calendar dates. [appLabels] maps source packages to display names.
 */
@Composable
fun BillEditorScreen(model: BillEditorModel, appLabels: Map<String, String> = emptyMap()) {
    ReadContent(model, Modifier.fillMaxSize()) { BillEditorScreenContent(model, appLabels) }
}

@Composable
private fun BillEditorScreenContent(model: BillEditorModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    var showDate by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    var dismissing by remember { mutableStateOf(false) }
    var replace by rememberSaveable { mutableStateOf(false) }
    val debts by model.replaceableDebts.collectAsState()
    val reviewing = s.reviewing
    val saveLabel = if (reviewing) "Confirm bill" else "Save bill"
    val save: () -> Unit = { if (reviewing) model.confirm() else model.save() }
    val saveEnabled = s.ready && !s.saving
    StickyActionScaffold(actions = {
            Button(onClick = save, enabled = saveEnabled, modifier = WideButton,
                colors = if (reviewing) ButtonDefaults.buttonColors(containerColor = MaterialTheme.accents.confirmed, contentColor = MaterialTheme.accents.onConfirmed)
                else ButtonDefaults.buttonColors()) {
                if (reviewing) Icon(painterResource(Res.drawable.symbol_check), null, Modifier.padding(end = 8.dp).size(18.dp))
                Text(saveLabel)
            }
    }, topBarAction = { TextButton(onClick = save, enabled = saveEnabled) { Text(saveLabel) } }) { contentModifier ->
        LazyColumn(contentModifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(vertical = 12.dp)) {
            if (s.error != null && !s.ready) item { Text(s.error!!, color = MaterialTheme.colorScheme.error) }
            if (reviewing) item {
                val source = s.original?.sourceApp?.let { appLabels[it] ?: it } ?: "a"
                val on = s.original?.createdAt?.toLocalDateTime(TimeZone.currentSystemDefault())?.date?.let { shortDate(it) }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusMark(confirmed = false, size = 16.dp)
                        Text("Detected from ${if (source == "a") "a" else "a $source"} notification${on?.let { " on $it" }.orEmpty()}. Check the amount and due date.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                }
            }
            if (reviewing && s.original?.captureId != null) item {
                Text("Source notification (device only): ${s.sourceText ?: "Raw text not retained. Turn on \"Keep raw text on device\" in the notification log to keep it for future notifications."}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { OutlinedTextField(s.name, { model.edit(name = it) }, label = { Text("Name") }, singleLine = true, isError = s.nameError != null,
                supportingText = s.nameError?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth()) }
            if (s.original == null && !reviewing) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Paying off a loan or installment? Add a debt instead.", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { model.navigate("debt-edit/0") }) { Text("Add debt") }
                }
            }
            item { MoneyField(s.amount, { model.edit(amount = it) }, label = { Text("Amount") },
                isError = s.amountError != null, supportingText = s.amountError?.let { { Text(it) } }, placeholder = { Text("0.00") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth()) }
            val bad = s.scheduleFieldErrors()
            item {
                val ruled = s.repeat in setOf(BillRepeat.LAST_WEEKDAY, BillRepeat.LAST_BUSINESS_DAY, BillRepeat.STATEMENT)
                OutlinedTextField(dateWithYear(s.due), {}, readOnly = true, label = { Text(if (ruled) "Starting from" else "Due date") },
                    modifier = Modifier.fillMaxWidth(), isError = bad.date != null, supportingText = bad.date?.let { { Text(it) } },
                    trailingIcon = { IconTooltip("Choose date") { IconButton(onClick = { showDate = true }) {
                        Icon(painterResource(Res.drawable.symbol_calendar_today), "Choose date") } } })
            }
            item {
                ChoiceField("Repeats", s.repeat.choiceLabel(s.due), repeatChoices, label = { it.choiceLabel(s.due) },
                    supporting = if (s.repeat == BillRepeat.LAST_WEEKDAY) "Uses the weekday of the date above." else null) { model.edit(repeat = it) }
            }
            if (s.repeat == BillRepeat.STATEMENT) item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(s.statementDay, { model.edit(statementDay = it.filter(Char::isDigit).take(2)) },
                        label = { Text("Statement day") }, singleLine = true, modifier = Modifier.weight(1f), isError = bad.statementDay != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { Text(bad.statementDay ?: "1 to 31") })
                    OutlinedTextField(s.daysAfter, { model.edit(daysAfter = it.filter(Char::isDigit).take(2)) },
                        label = { Text("Days after statement") }, singleLine = true, modifier = Modifier.weight(1f), isError = bad.daysAfter != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { Text(bad.daysAfter ?: "Due this many days later") })
                }
            }
            item {
                OutlinedTextField(s.windowDays, { model.edit(windowDays = it.filter(Char::isDigit).take(2)) },
                    label = { Text("Billing window (days)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = bad.window != null,
                    supportingText = { Text(bad.window ?: "Days before the due date you can pay. Leave empty for a fixed date.") })
            }
            s.previewDates()?.let { windows ->
                item {
                    val dates = windows.joinToString(", ") { (start, end) -> billWindowText(start, end) }
                    Text((if (s.repeat == BillRepeat.ONCE) "Due " else "Next due: ") + dates,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { CategoryField(s.category, s.categories, parentOf = s.categoryParents, categoryIds = s.categoryIds) { model.chooseCategory(it) } }
            item {
                ChoiceField("Pay from account", s.accounts.find { it.id == s.accountId }?.name ?: "Any account", listOf<Account?>(null) + s.accounts.sortedByDescending { it.pinned },
                    label = { it?.name ?: "Any account" }) { model.edit(accountId = it?.id) }
            }
            if (reviewing) item { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { if (s.dirty) dismissing = true else model.dismiss() }) { Text("Dismiss") } }
            else if (s.original != null) {
                if (s.original?.replacedByDebtId == null && debts.isNotEmpty()) item { TextButton(onClick = { replace = true }) { Text("Replace with debt") } }
                item { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { delete = true }) { Text("Delete bill") } }
            }
        }
    }
    val original = s.original
    if (dismissing) DeleteUnsavedDialog("Dismiss bill?", onDelete = { dismissing = false; model.dismiss() }, onDismiss = { dismissing = false }, confirm = "Dismiss")
    if (replace && original != null) ReplaceWithDebtSheet(model, original, debts, onDismiss = { replace = false })
    if (showDate) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = s.due.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { showDate = false },
            confirmButton = { TextButton(onClick = {
                pickerState.selectedDateMillis?.let { ms -> model.edit(due = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                showDate = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = pickerState) } }
    }
    if (delete) AlertDialog(onDismissRequest = { delete = false }, title = { Text("Delete bill?") },
        text = { Text("Payments already recorded stay in your transactions.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { delete = false; model.delete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } })
}

/** Picks a debt, previews what moves, then replaces the bill; no Undo. */
@Composable
private fun ReplaceWithDebtSheet(model: BillEditorModel, bill: Bill, debts: List<DebtStatus>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<DebtStatus?>(null) }
    var preview by remember { mutableStateOf<DebtReplacement?>(null) }
    var missing by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        val debt = chosen
        val p = preview
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (debt == null) {
                Text("Replace ${bill.name} with a debt", style = MaterialTheme.typography.titleLarge)
                debts.forEach { d ->
                    ListItem(
                        onClick = { chosen = d; preview = null; missing = false
                            scope.launch { preview = model.previewReplacement(bill, d.debt.id); missing = preview == null } },
                        content = { Text(d.debt.name, style = MaterialTheme.typography.titleMedium) },
                        supportingContent = { Text("${money(d.remainingMinor)} left", style = MaterialTheme.typography.bodySmall.tabular(), color = muted) },
                    )
                }
                TextButton(onClick = onDismiss, Modifier.fillMaxWidth()) { Text("Cancel") }
            } else {
                Text("Replace ${bill.name} with ${debt.debt.name}?", style = MaterialTheme.typography.titleLarge)
                if (missing) Text("This debt is no longer available.", color = MaterialTheme.colorScheme.error)
                else if (p == null) Text("Checking payments…", color = muted)
                else {
                    Text("${p.moving.size} recorded ${if (p.moving.size == 1) "payment" else "payments"} will count toward ${debt.debt.name}." +
                        if (p.alreadyLinked.isNotEmpty()) " ${p.alreadyLinked.size} already do." else "")
                    Text(if (p.remainingAfterMinor < 0) "Overpaid by ${money(-p.remainingAfterMinor)}" else "Left to pay after: ${money(p.remainingAfterMinor)}",
                        style = MaterialTheme.typography.bodyMedium.tabular())
                    Text("The bill stops showing and reminding. Due notices for it from the same app are ignored.", style = MaterialTheme.typography.bodySmall, color = muted)
                    p.blockedBy?.let { Text("A payment on this bill is already linked to $it. Unlink it there first.", color = MaterialTheme.colorScheme.error) }
                }
                Button(onClick = { model.replaceWithDebt(bill, debt.debt.id) { onDismiss(); model.navigate("bills") } },
                    enabled = p != null && p.blockedBy == null, modifier = WideButton) { Text("Replace") }
                TextButton(onClick = onDismiss, Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}

/** Home line: the next payment due, with Pay when [pay] is given. Never merged into the balance. */
@Composable
internal fun NextBillLine(next: NextBill?, hidden: Boolean, open: () -> Unit, pay: (() -> Unit)? = null) {
    if (next == null) return
    ListItem(onClick = open, modifier = Modifier.padding(top = 8.dp).clip(MaterialTheme.shapes.large),
        leadingContent = { Icon(painterResource(Res.drawable.symbol_event_upcoming), "Next bill") },
        trailingContent = {
            if (pay != null) FilledTonalButton(onClick = pay,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Pay ${next.name}" }) { Text("Pay") }
            else Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, modifier = mirroredIconModifier())
        },
        supportingContent = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(money(next.amountMinor), style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.onSurface,
                    modifier = hiddenMoneyModifier(hidden))
                Text(dueWords(next.days), style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterVertically))
            }
        },
        content = { Text(next.name, style = MaterialTheme.typography.titleMedium) })
}
