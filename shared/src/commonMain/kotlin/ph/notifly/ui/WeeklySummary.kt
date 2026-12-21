@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_chevron_left
import notifly.shared.generated.resources.symbol_chevron_right
import org.jetbrains.compose.resources.painterResource
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.inCurrency
import ph.notifly.domain.model.ReconciliationRecord
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.ReconciliationRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular
import kotlin.math.abs

/** A category's confirmed spending in a week and in the week before it; either can be zero, never both. */
data class WeeklyChange(val category: String, val spent: Long, val previous: Long) {
    val delta get() = spent - previous
}

enum class ReconcileReason { UNRESOLVED, CHANGED, NEVER, STALE }

/** [lastDay] is the day of the account's latest reconciliation record, or null when it has none. */
data class ReconcileReminder(val account: Account, val reason: ReconcileReason, val lastDay: LocalDate?)

data class WeeklySummary(
    val start: LocalDate,
    val week: CashFlow,
    val previous: CashFlow,
    /** At most [WEEKLY_CHANGES] categories whose spending moved, largest movement first. */
    val changes: List<WeeklyChange>,
    /** Transfer fees in either week; null when neither week had any. */
    val fees: WeeklyChange?,
    val reminders: List<ReconcileReminder>,
) {
    val end: LocalDate get() = start.plus(6, DateTimeUnit.DAY)
}

internal const val WEEKLY_CHANGES = 3
internal const val RECONCILE_STALE_DAYS = 30

/** Monday of the last Monday-to-Sunday week that has fully ended before [today]. */
internal fun lastCompletedWeek(today: LocalDate): LocalDate = today.minus(today.dayOfWeek.ordinal + 7, DateTimeUnit.DAY)

/**
 * The weekly summary for the Monday [start]: confirmed cash flow and category spending against the week before, counted
 * like Stats ([rows] are personal-share rows without debt disbursements), and statement-comparison reminders.
 * A reminder covers each open account whose latest reconciliation record is unresolved or changed, and each open account
 * with confirmed activity in [activity] that week whose last reconciled comparison is missing or over
 * [RECONCILE_STALE_DAYS] days before the week's end. No amount here is estimated; categories that did not move are left out.
 */
fun weeklySummary(rows: List<Transaction>, activity: List<Transaction>, accounts: List<Account>, records: List<ReconciliationRecord>,
                  start: LocalDate, zone: TimeZone, parentOf: Map<String, String> = emptyMap()): WeeklySummary {
    val end = start.plus(6, DateTimeUnit.DAY)
    val week = rangeInsights(rows, start, end, zone, parentOf = parentOf)
    val before = rangeInsights(rows, start.minus(7, DateTimeUnit.DAY), start.minus(1, DateTimeUnit.DAY), zone, parentOf = parentOf)
    val now = week.categories.associate { it.category to it.spent }
    val then = before.categories.associate { it.category to it.spent }
    val shares = (now.keys + then.keys).map { WeeklyChange(it, now[it] ?: 0L, then[it] ?: 0L) }
    val changes = shares.filter { it.category != TRANSFER_FEES && it.delta != 0L }
        .sortedWith(compareByDescending<WeeklyChange> { abs(it.delta) }.thenBy { it.category }).take(WEEKLY_CHANGES)
    val active = activity.filter { it.status == TransactionStatus.CONFIRMED }
        .filter { it.occurredAt.toLocalDateTime(zone).date in start..end }
        .flatMap { listOfNotNull(it.accountId, it.toAccountId) }.toSet()
    val staleBefore = end.minus(RECONCILE_STALE_DAYS, DateTimeUnit.DAY)
    val reminders = accounts.filter { !it.archived && it.currency == "PHP" }.mapNotNull { account ->
        val latest = records.filter { it.accountId == account.id }.maxWithOrNull(compareBy({ it.endMillis }, { it.id }))
        val day = latest?.day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val reason = when {
            latest?.changed == true -> ReconcileReason.CHANGED
            latest != null && !latest.reconciled -> ReconcileReason.UNRESOLVED
            account.id !in active -> null
            latest == null -> ReconcileReason.NEVER
            day == null || day < staleBefore -> ReconcileReason.STALE
            else -> null
        }
        reason?.let { ReconcileReminder(account, it, day) }
    }.sortedBy { it.account.name.lowercase() }
    return WeeklySummary(start, week.current, before.current, changes, shares.find { it.category == TRANSFER_FEES }, reminders)
}

/** Percent-encodes [value] for one segment of a navigation route; Navigation decodes it back. */
internal fun routeValue(value: String): String = value.encodeToByteArray().joinToString("") { byte ->
    val c = (byte.toInt() and 0xFF).toChar()
    if (c.isLetterOrDigit() && c.code < 128 || c in "-._~") c.toString() else "%" + (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
}

data class WeeklySummaryState(
    val summary: WeeklySummary? = null,
    /** Monday of the latest completed week; the summary cannot move past it. */
    val latest: LocalDate? = null,
    /** Transactions and captured drafts waiting for review now, not only those from this week. */
    val pending: Int = 0,
    val hasDrafts: Boolean = false,
    /** Parent categories with sub-categories open their breakdown; others open the ledger. */
    val parentIds: Map<String, Long> = emptyMap(),
    val hideAmounts: Boolean = true,
)

class WeeklySummaryModel(repository: TransactionRepository, preferences: AppPreferences, ledger: LedgerRepository,
                         debts: DebtRepository?, reconciliations: ReconciliationRepository?, week: LocalDate?,
                         computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    // Any day in the requested week selects that week's Monday.
    private val requested = MutableStateFlow(week?.let { it.minus(it.dayOfWeek.ordinal, DateTimeUnit.DAY) })
    val state = combine(
        combine(repository.observePersonalSpending(debts), repository.observeAll(), disbursementIds(debts), ::Triple),
        combine(ledger.observeAccounts(), ledger.observeCategories(), reconciliations?.observeAll() ?: flowOf(emptyList()), ::Triple),
        ledger.observeDrafts(), preferences.hideAmounts, combine(localToday(), requested, ::Pair),
    ) { (rows, gross, excluded), (accounts, categories, records), drafts, hide, (today, request) ->
        val latest = lastCompletedWeek(today)
        val tree = categoryTree(categories)
        val summary = weeklySummary(rows.filter { it.id !in excluded }.inCurrency(), gross.inCurrency(), accounts, records, minOf(request ?: latest, latest),
            TimeZone.currentSystemDefault(), tree.parentOf)
        WeeklySummaryState(summary, latest, gross.count { it.status != TransactionStatus.CONFIRMED } + drafts.size, drafts.isNotEmpty(),
            tree.parentIds, hide)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WeeklySummaryState())

    fun move(weeks: Int) {
        val shown = state.value.summary?.start ?: return
        requested.value = shown.plus(weeks * 7, DateTimeUnit.DAY)
    }
}

private fun weekLabel(s: WeeklySummary) = "${shortDate(s.start)} – ${shortDate(s.end)}, ${s.end.year}"

/** "₱120.00 more than the week before" style wording; the comparison is always named. */
internal fun changeText(change: WeeklyChange): String = when {
    change.previous == 0L -> "New this week"
    change.spent == 0L -> "None this week, ${money(change.previous)} the week before"
    change.delta > 0 -> "${money(change.delta)} more than the week before"
    change.delta < 0 -> "${money(-change.delta)} less than the week before"
    else -> "Same as the week before"
}

internal fun reminderText(r: ReconcileReminder): String {
    val on = r.lastDay?.let { " on ${dateWithYear(it)}" }.orEmpty()
    return when (r.reason) {
        ReconcileReason.UNRESOLVED -> "Last comparison$on is unresolved"
        ReconcileReason.CHANGED -> "Transactions changed after the last comparison$on"
        ReconcileReason.NEVER -> "Used this week and never compared with a statement"
        ReconcileReason.STALE -> "Used this week; last compared over $RECONCILE_STALE_DAYS days ago$on"
    }
}

/**
 * The weekly summary: confirmed spending against the week before, the categories that moved most, transfer fees, the
 * current review queue and statement-comparison reminders. Every row opens where the person can act on it.
 */
@Composable
fun WeeklySummaryScreen(model: WeeklySummaryModel) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    if (read.failed && !read.loaded) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    val w = s.summary ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val hidden = s.hideAmounts
    val range = "${w.start}:${w.end}"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (read.failed) item { ReadErrorBanner(true, model::retryRead) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { model.move(-1) }) { Icon(painterResource(Res.drawable.symbol_chevron_left), "Previous week") }
                Text(weekLabel(w), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { model.move(1) }, enabled = w.start < (s.latest ?: w.start)) {
                    Icon(painterResource(Res.drawable.symbol_chevron_right), "Next week")
                }
            }
        }
        item {
            Card(onClick = { model.navigate("insights?start=${w.start}&end=${w.end}") }, modifier = Modifier.fillMaxWidth(), colors = brandCardColors()) {
                Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Confirmed spending", style = MaterialTheme.typography.titleMedium)
                    Text(money(w.week.spent), style = MaterialTheme.typography.headlineMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    Text("Week before: ${money(w.previous.spent)}", style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
                    Text("Money in: ${money(w.week.income)} · week before: ${money(w.previous.income)}", style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
                    Text("Open in Stats", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = Space.sm))
                }
            }
        }
        item { SectionHeader("Changes from the week before", topPadding = Space.md) }
        if (w.changes.isEmpty()) item {
            Text(if (w.week.spent == 0L && w.previous.spent == 0L) "No confirmed spending in either week."
                else "No category spent a different amount than the week before.",
                Modifier.padding(horizontal = Space.xs), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(w.changes, key = { "change:${it.category}" }) { change ->
            val parent = s.parentIds[change.category]
            SummaryRow(change.category, changeText(change), money(change.spent), hidden, moneyInSupport = change.previous != 0L && change.delta != 0L) {
                model.navigate(if (parent != null) "insights/category/$parent?start=${w.start.toEpochDays()}&end=${w.end.toEpochDays()}"
                    else "transactions?filter=category:$range:${routeValue(change.category)}")
            }
        }
        w.fees?.let { fees ->
            item { SectionHeader("Fees", topPadding = Space.md) }
            item {
                SummaryRow(TRANSFER_FEES, changeText(fees), money(fees.spent), hidden, moneyInSupport = fees.previous != 0L && fees.delta != 0L) {
                    model.navigate("transactions?filter=transfers:$range")
                }
            }
        }
        if (s.pending > 0) {
            item { SectionHeader("In review", topPadding = Space.md) }
            item {
                SummaryRow("${s.pending} transaction${if (s.pending == 1) "" else "s"} to review",
                    "As of now, from any week. Not counted until confirmed.", null, hidden, leading = { StatusMark(confirmed = false) }) {
                    model.navigate(if (s.hasDrafts) "account-review" else "transactions?filter=review")
                }
            }
        }
        if (w.reminders.isNotEmpty()) {
            item { SectionHeader("Compare with statements", topPadding = Space.md) }
            items(w.reminders, key = { "account:${it.account.id}" }) { r ->
                SummaryRow(r.account.name, reminderText(r), null, hidden) { model.navigate("reconcile/${r.account.id}") }
            }
        }
        item {
            Text("Confirmed transactions only, counted like Stats. Each comparison is with the week before.",
                Modifier.padding(top = Space.md, start = Space.xs, end = Space.xs), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SummaryRow(title: String, supporting: String, amount: String?, hidden: Boolean, moneyInSupport: Boolean = false,
                       leading: (@Composable () -> Unit)? = null, open: () -> Unit) {
    ListItem(
        onClick = open,
        modifier = Modifier.clip(MaterialTheme.shapes.large),
        leadingContent = leading,
        content = { Text(title) },
        supportingContent = { Text(supporting, modifier = hiddenMoneyModifier(hidden && moneyInSupport)) },
        trailingContent = amount?.let { { Text(it, style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden)) } },
    )
}
