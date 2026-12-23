package ph.notifly.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.SpendableRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular
import kotlin.time.Clock

data class SpendableState(
    val loaded: Boolean = false,
    val hideAmounts: Boolean = true,
    val today: LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
    val estimate: SpendableEstimate? = null,
    val accounts: List<Account> = emptyList(),
    val choices: Set<String> = emptySet(),
    val income: List<ExpectedIncome> = emptyList(),
    val hasGoalReserves: Boolean = false,
)

/** Builds the estimate from the same due payments, goals and balances the Bills tab and Home show. */
class SpendableModel(bills: BillsModel, ledger: LedgerRepository, transactions: TransactionRepository,
                     private val repository: SpendableRepository, preferences: AppPreferences) : ScreenModel() {
    private class Inputs(val bills: BillsState, val accounts: List<Account>, val rows: List<Transaction>, val choices: Set<String>, val income: List<ExpectedIncome>)
    val state = combine(bills.state, ledger.observeAccounts(), transactions.observeAll(), repository.observeChoices(), repository.observeIncome(), ::Inputs)
        .combine(preferences.paySchedule) { i, schedule ->
            val balances = accountBalances(i.accounts, i.rows).associate { it.account.id to it.estimate }
            SpendableState(loaded = i.bills.loaded, today = i.bills.today, accounts = i.accounts.filter { !it.archived && it.currency == Currencies.DEFAULT }, choices = i.choices, income = i.income,
                hasGoalReserves = i.bills.goalStatuses.any { it.askMinor != null && it.schedule != null },
                estimate = spendableEstimate(schedule, i.accounts, balances, i.bills.duePayments, i.bills::calendar, i.bills.goalStatuses, i.income, i.rows, i.choices, i.bills.today))
        }.combine(preferences.hideAmounts) { s, hide -> s.copy(hideAmounts = hide) }
        .guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SpendableState())

    fun setChoice(key: String, on: Boolean) { work { repository.setChoice(key, on) } }
    fun saveIncome(income: ExpectedIncome, onSaved: () -> Unit) { work {
        runCatching { repository.saveIncome(income) }.onSuccess { onSaved() }
            .onFailure { if (it is IllegalArgumentException) mutableEvents.emit(UiEvent.Message(it.message ?: "Check the income and try again.", unchanged = true)) else throw it }
    } }
    fun deleteIncome(id: Long) { work { repository.deleteIncome(id) } }
}

@Composable
internal fun SpendableCard(s: SpendableState, stale: Boolean = false, retry: () -> Unit = {}, open: (() -> Unit)? = null) {
    if (!s.loaded) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val action = if (stale) retry else open
    Card(if (action == null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().semantics { role = Role.Button }.clickable(onClick = action), shape = MaterialTheme.shapes.extraLarge, colors = brandCardColors()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (val e = s.estimate) {
                is SpendableEstimate.Estimate -> {
                    Text("Spendable until ${shortDate(e.payday)} · Estimate", style = MaterialTheme.typography.labelLarge)
                    val short = e.shortfall
                    Text(if (short) "Short by ${money(-e.spendableMinor)}" else money(e.spendableMinor),
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
                        color = if (short) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = hiddenMoneyModifier(s.hideAmounts))
                    e.perDayMinor?.let {
                        Text("About ${money(it)} a day", style = MaterialTheme.typography.bodySmall.tabular(), color = muted, modifier = hiddenMoneyModifier(s.hideAmounts))
                    }
                }
                is SpendableEstimate.InsufficientData -> {
                    Text("Spendable until payday", style = MaterialTheme.typography.labelLarge)
                    Text(e.missing.joinToString(" ") { if (it == SpendableMissing.PAY_SCHEDULE) "Set your pay schedule to see an estimate." else "Count at least one account toward your estimate." },
                        style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                null -> Unit
            }
            if (stale) Text("Couldn't refresh. Tap to try again.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
fun SpendableScreen(model: SpendableModel, openPaySchedule: () -> Unit) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        SpendableCard(s, stale = read.failed, retry = model::retryRead)
        when (val e = s.estimate) {
            is SpendableEstimate.InsufficientData -> if (SpendableMissing.PAY_SCHEDULE in e.missing) TextButton(openPaySchedule) { Text("Set pay schedule") }
            is SpendableEstimate.Estimate -> {
                Text("An estimate of what you can spend before ${shortDate(e.payday)}: your counted balances, less what's due before then. Pending captures aren't counted.",
                    style = MaterialTheme.typography.bodyMedium, color = muted)
                BreakdownLine("Counted balances", e.balanceMinor, s.hideAmounts)
                BreakdownLine("Due before payday", -e.obligationMinor, s.hideAmounts)
                if (SpendableKeys.GOAL_RESERVES in s.choices) BreakdownLine("Goal set-asides", -e.reserveMinor, s.hideAmounts)
                if (e.pendingCount > 0) BreakdownLine("${e.pendingCount} pending, not counted", e.pendingMinor, s.hideAmounts, muted = true)
            }
            null -> Unit
        }
        Text("Accounts counted", style = MaterialTheme.typography.titleMedium)
        s.accounts.filter { it.type != AccountType.CARD && !it.excludedFromBalance }.forEach { a ->
            val on = SpendableKeys.account(a.id) !in s.choices
            ToggleRow(a.name, null, on) { model.setChoice(SpendableKeys.account(a.id), !it) }
        }
        (s.estimate as? SpendableEstimate.Estimate)?.let { e ->
            Text("Due before payday", style = MaterialTheme.typography.titleMedium)
            if (e.obligations.isEmpty()) Text("No payments due before payday.", color = muted)
            e.obligations.forEach { o ->
                ToggleRow(o.payment.name, "${shortDate(o.payment.dueOn)} · ${if (s.hideAmounts) "•••" else money(o.payment.amountMinor)}", !o.excluded) {
                    model.setChoice(SpendableKeys.due(o.payment), !it)
                }
            }
        }
        if (s.hasGoalReserves) ToggleRow("Reserve goal set-asides", "Holds back this period's planned set-asides you haven't recorded yet. Moves no money and adds no transfer.", SpendableKeys.GOAL_RESERVES in s.choices) {
            model.setChoice(SpendableKeys.GOAL_RESERVES, it)
        }
        Text("Expected income", style = MaterialTheme.typography.titleMedium)
        Text("Shown here only; it isn't added to your estimate until it arrives.", style = MaterialTheme.typography.bodySmall, color = muted)
        s.income.forEach { i ->
            ListItem(headlineContent = { Text(i.name) }, supportingContent = { Text(shortDate(i.on)) },
                trailingContent = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(money(i.amountMinor), style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(s.hideAmounts))
                    TextButton({ model.deleteIncome(i.id) }) { Text("Remove") }
                } })
        }
        OutlinedButton({ editing = true }) { Text("Add expected income") }
    }
    if (editing) IncomeDialog(s.today, { editing = false }) { income -> model.saveIncome(income) { editing = false } }
}

@Composable
private fun BreakdownLine(label: String, minor: Long, hidden: Boolean, muted: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        Text(money(minor), style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
    }
}

@Composable
private fun ToggleRow(title: String, detail: String?, on: Boolean, change: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = detail?.let { { Text(it) } },
        trailingContent = { Switch(checked = on, onCheckedChange = null) },
        modifier = Modifier.semantics { role = Role.Switch }.clickable { change(!on) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncomeDialog(today: LocalDate, dismiss: () -> Unit, save: (ExpectedIncome) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var on by rememberSaveable { mutableStateOf(today.toString()) }
    var picking by remember { mutableStateOf(false) }
    val minor = parseAmountMinor(amount)
    AlertDialog(onDismissRequest = dismiss, title = { Text("Expected income") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
            MoneyField(amount, { amount = it }, { Text("Amount") }, isError = amount.isNotBlank() && minor == null)
            OutlinedTextField(shortDate(LocalDate.parse(on)), {}, readOnly = true, label = { Text("Arrives on") },
                trailingIcon = { TextButton({ picking = true }) { Text("Change") } })
        } },
        confirmButton = { TextButton(enabled = minor != null && name.isNotBlank(), onClick = { save(ExpectedIncome(name = name.trim(), amountMinor = minor!!, on = LocalDate.parse(on))) }) { Text("Save") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(on).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { TextButton({
                state.selectedDateMillis?.let { on = kotlin.time.Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date.toString() }
                picking = false
            }) { Text("OK") } },
            dismissButton = { TextButton({ picking = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = state) } }
    }
}
