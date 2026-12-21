@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.Space

data class MonthlyReportState(
    val report: MonthlyReport? = null,
    val month: LocalDate? = null,
    val today: LocalDate? = null,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val accounts: List<Account> = emptyList(),
    val selected: Set<Long> = emptySet(),
    val sections: ReportSections = ReportSections(),
    val hidden: Boolean = true,
    val loaded: Boolean = false,
)

private class ReportData(val rows: List<Transaction>, val gross: List<Transaction>, val accounts: List<Account>, val excluded: Set<Long>, val categories: List<Category>)

/** Builds a report from the same adjusted rows as Stats; nothing here is stored or sent anywhere. */
class MonthlyReportModel(
    repository: TransactionRepository, ledger: LedgerRepository, preferences: AppPreferences, debts: DebtRepository? = null,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ScreenModel() {
    private val requestedMonth = MutableStateFlow<LocalDate?>(null)
    private val requestedAccounts = MutableStateFlow<Set<Long>>(emptySet())
    private val requestedSections = MutableStateFlow(ReportSections())
    private val data = combine(repository.observePersonalSpending(debts), repository.observeAll(), ledger.observeAccounts(),
        disbursementIds(debts), ledger.observeCategories(), ::ReportData)

    val state = combine(data, combine(requestedMonth, requestedAccounts, requestedSections, ::Triple),
        combine(preferences.hideAmounts, localToday(), ::Pair)) { d, (month, picked, sections), (hide, today) ->
        val zone = TimeZone.currentSystemDefault()
        val current = LocalDate(today.year, today.month, 1)
        val earliest = d.gross.filter { it.status == TransactionStatus.CONFIRMED }
            .minOfOrNull { it.occurredAt.toLocalDateTime(zone).date }?.let { LocalDate(it.year, it.month, 1) }
        val fallback = lastCompletedMonth(today).let { if (earliest != null && it < earliest) current else it }
        val shown = minOf(month ?: fallback, current)
        val selected = picked.intersect(d.accounts.map { it.id }.toSet())
        val tree = categoryTree(d.categories)
        MonthlyReportState(
            report = monthlyReport(d.rows, d.gross, d.accounts, d.excluded, shown, today, zone, selected, tree.parentOf, tree.incomeParentOf),
            month = shown, today = today,
            canGoBack = earliest != null && shown > earliest, canGoForward = shown < current,
            accounts = d.accounts.sortedWith(compareBy({ it.archived }, { it.name.lowercase() })),
            selected = selected, sections = sections, hidden = hide, loaded = true,
        )
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MonthlyReportState())

    fun showMonth(month: LocalDate) { requestedMonth.value = month }
    fun allAccounts() { requestedAccounts.value = emptySet() }
    fun toggleAccount(id: Long) = requestedAccounts.update { if (id in it) it - id else it + id }
    fun setSections(sections: ReportSections) { requestedSections.value = sections }
    suspend fun announce(text: String) = mutableEvents.emit(UiEvent.Message(text))
}

private fun reportFilename(month: LocalDate) = "notifly_report_${month.year}-${(month.month.ordinal + 1).toString().padStart(2, '0')}.pdf"

@Composable
internal fun MonthlyReportScreen(model: MonthlyReportModel, demo: Boolean) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    val saver = rememberReportPdfSaver(
        pages = { s.report?.let { layoutReport(it, s.sections, s.today ?: it.end) }.orEmpty() },
        onMessage = model::announce,
    )
    var confirming by rememberSaveable { mutableStateOf(false) }
    val report = s.report
    val month = s.month
    val stack = LocalDensity.current.fontScale > 1.2f
    Column(Modifier.fillMaxSize()) {
        ReadErrorBanner(read.failed, model::retryRead)
        if (!s.loaded || report == null || month == null) { LoadingIndicator(); return@Column }
        val empty = report.rowCount == 0 && report.income == 0L && report.spent == 0L && report.transfersWithin + report.transfersOut + report.transfersIn == 0L
        val unavailable = when {
            demo -> "Switch off demo mode to export a report."
            !saver.available -> "PDF export is available on Android."
            saver.busy -> "Saving…"
            empty -> "Nothing confirmed in this period."
            else -> null
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item {
                Text("Choose a month and the accounts to include, check the preview, then save a PDF. Only confirmed transactions are counted, the same way Stats counts them.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(reportMonthLabel(month), style = MaterialTheme.typography.titleLarge)
                        if (report.inProgress) Text("In progress, through ${dateWithYear(report.end)}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconTooltip("Previous month") { IconButton(onClick = { model.showMonth(month.minus(1, DateTimeUnit.MONTH)) }, enabled = s.canGoBack) {
                        Icon(painterResource(Res.drawable.symbol_chevron_left), "Previous month", modifier = mirroredIconModifier()) } }
                    IconTooltip("Next month") { IconButton(onClick = { model.showMonth(month.plus(1, DateTimeUnit.MONTH)) }, enabled = s.canGoForward) {
                        Icon(painterResource(Res.drawable.symbol_chevron_right), "Next month", modifier = mirroredIconModifier()) } }
                }
            }
            item {
                Text("Accounts", style = MaterialTheme.typography.titleSmall)
                FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(selected = s.selected.isEmpty(), onClick = model::allAccounts, label = { Text("All accounts") })
                    s.accounts.forEach { account ->
                        FilterChip(selected = account.id in s.selected, onClick = { model.toggleAccount(account.id) },
                            label = { Text(if (account.archived) "${account.name} (archived)" else account.name) })
                    }
                }
            }
            item {
                Text("Include", style = MaterialTheme.typography.titleSmall)
                Text("The summary and transfers are always included.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SectionToggle("Spending and income by category", s.sections.categories) { model.setSections(s.sections.copy(categories = it)) }
                SectionToggle("Totals for each account", s.sections.accounts) { model.setSections(s.sections.copy(accounts = it)) }
                SectionToggle("Every transaction", s.sections.transactions) { model.setSections(s.sections.copy(transactions = it)) }
            }
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(Space.lg)) {
                        Text("Preview", style = MaterialTheme.typography.titleMedium)
                        Text("${reportPeriodLabel(report)} · ${reportAccountsLabel(report)}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(Space.sm))
                        if (empty) Text("Nothing confirmed in this period.", style = MaterialTheme.typography.bodyMedium)
                        else {
                            Fact("Income", money(report.income), true, s.hidden, stack)
                            Fact(if (report.transferFees > 0) "Spent, including ${money(report.transferFees)} transfer fees" else "Spent", money(report.spent), true, s.hidden, stack)
                            Fact("Net", money(report.net), true, s.hidden, stack)
                            if (report.adjustments != 0L) Text("Spent counts your share, after ${money(report.adjustments)} of refunds, shared costs and repayments.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = hiddenMoneyModifier(s.hidden))
                            Fact(if (report.allAccounts) "Moved between your accounts" else "Moved between selected accounts", money(report.transfersWithin), true, s.hidden, stack)
                            if (!report.allAccounts) {
                                Fact("Transferred out of the selection", money(report.transfersOut), true, s.hidden, stack)
                                Fact("Transferred into the selection", money(report.transfersIn), true, s.hidden, stack)
                            }
                            Spacer(Modifier.height(Space.sm))
                            Text("Also in the PDF", style = MaterialTheme.typography.labelLarge)
                            Text(listOfNotNull(
                                if (s.sections.categories) "${report.expenseCategories.size} spending and ${report.incomeCategories.size} income categories" else null,
                                if (s.sections.accounts) "${report.accountLines.size} ${if (report.accountLines.size == 1) "account" else "accounts"}" else null,
                                if (s.sections.transactions) "${report.rowCount} ${if (report.rowCount == 1) "row" else "rows"}" +
                                    (if (report.rowsTruncated) " (the first ${report.rows.size} are listed)" else "") else null,
                            ).ifEmpty { listOf("Nothing beyond the summary") }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                            if (report.unconfirmed > 0) Text("${report.unconfirmed} ${if (report.unconfirmed == 1) "row" else "rows"} waiting for review aren't counted.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(Space.sm))
                        Text("Never included: notes, tags, notification text or images.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Button(onClick = { confirming = true }, enabled = unavailable == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Save PDF…") }
                Text(unavailable ?: "The PDF is a readable file, not encrypted. Anyone who has it can read what it lists. To move your data, use an encrypted backup.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Space.sm))
            }
        }
    }
    if (confirming && month != null) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Save a readable PDF?") },
        text = { Text("This PDF isn't encrypted. Anyone with the file can read the amounts, merchants and categories it lists. It never includes notes, tags, notification text or images. You'll choose where to save it, then confirm your PIN if one is set.") },
        confirmButton = { TextButton(onClick = { confirming = false; saver.save(reportFilename(month)) }) { Text("Choose location") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}

@Composable
private fun SectionToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = Space.md))
    }
}
