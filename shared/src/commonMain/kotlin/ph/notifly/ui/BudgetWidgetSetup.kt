package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_close
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.periodsInFourYears
import ph.notifly.domain.model.convertLimit
import ph.notifly.domain.model.budgetSchedule
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.periodOn
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

/**
 * One budget widget's settings. [anchor] is the first day of any period; Monthly uses its day of month.
 * When [followBudgets], cadence/anchor/limit are ignored and the widget uses the budget period and the
 * overall cap's effective limit.
 */
data class BudgetWidgetConfig(val cadence: BudgetCadence, val anchor: LocalDate, val limitMinor: Long, val followBudgets: Boolean = false)

/**
 * Sets up a Remaining budget widget. [quiet] (App Lock or hidden amounts) keeps saved and suggested
 * amounts off this screen, since the launcher opens it without unlocking; a blank amount keeps [initial]'s.
 * [effectiveCapMinor] is the overall budget's effective limit; null disables the Overall budget option.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetWidgetSetup(initial: BudgetWidgetConfig?, paySchedule: PaySchedule?, monthlyCapMinor: Long?, quiet: Boolean,
    budgetPeriod: BudgetPeriod? = null, effectiveCapMinor: Long? = null,
    onSave: (BudgetWidgetConfig) -> Unit, onClose: () -> Unit) {
    val today = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
    val budgetsPeriod = budgetPeriod ?: BudgetPeriod()
    var follow by rememberSaveable { mutableStateOf(initial?.followBudgets ?: (initial == null && effectiveCapMinor != null)) }
    var cadence by rememberSaveable { mutableStateOf(initial?.cadence ?: if (paySchedule != null) BudgetCadence.PAY_SCHEDULE else BudgetCadence.MONTHLY) }
    // Until a day is picked, weeks start on Monday and months on the 1st.
    var pickedDays by rememberSaveable { mutableStateOf(initial?.anchor?.toEpochDays()) }
    fun anchorFor(option: BudgetCadence) = pickedDays?.let(LocalDate::fromEpochDays)
        ?: if (option == BudgetCadence.MONTHLY) LocalDate(today.year, today.month, 1) else today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    val anchor = anchorFor(cadence)
    var amount by rememberSaveable { mutableStateOf(initial?.limitMinor?.takeIf { !quiet }?.let(::amountText).orEmpty()) }
    var edited by rememberSaveable { mutableStateOf(initial != null) }
    val widgetSchedule = budgetSchedule(cadence, anchor, paySchedule)
    val period = widgetSchedule.periodOn(today)
    // The cap is stored per budget period; spread the same yearly amount over the widget's period.
    val suggested = monthlyCapMinor?.takeIf { !quiet }?.let {
        runCatching { convertLimit(it, budgetsPeriod.schedule(paySchedule).periodsInFourYears(), widgetSchedule.periodsInFourYears()) }.getOrNull()
    }?.takeIf { it > 0 }
    LaunchedEffect(suggested) { if (!edited && suggested != null) amount = amountText(suggested) }
    val parsed = parseAmountMinor(amount)?.takeIf { it > 0 }
    val limit = parsed ?: initial?.limitMinor?.takeIf { quiet && amount.isBlank() }
    val invalid = amount.isNotBlank() && parsed == null

    FoldableRegion(Modifier.fillMaxSize()) {
        Scaffold(topBar = {
            TopAppBar(title = { Text("Remaining budget") }, navigationIcon = {
                IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.symbol_close), contentDescription = "Close") }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                Text("Shows what's left to spend this period. Only confirmed expenses count; drafts waiting for review show on their own line.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    Text("Resets", style = MaterialTheme.typography.titleSmall)
                    WidgetOptionRow(follow, effectiveCapMinor != null, "Overall budget",
                        if (effectiveCapMinor != null) "Follows your ${budgetPeriodAdjective(budgetsPeriod.cadence).lowercase()} budget and carry-over"
                        else "Set an overall budget in Budgets first") { follow = true }
                    listOf(
                        BudgetCadence.WEEKLY to ("Weekly" to "Every ${weekdayName(anchorFor(BudgetCadence.WEEKLY))}"),
                        BudgetCadence.FORTNIGHTLY to ("Biweekly" to "Every other ${weekdayName(anchorFor(BudgetCadence.FORTNIGHTLY))}"),
                        BudgetCadence.MONTHLY to ("Monthly" to "On the ${dayLabel(anchorFor(BudgetCadence.MONTHLY).day)}"),
                        BudgetCadence.PAY_SCHEDULE to ("On payday" to (paySchedule?.let(::paySummary) ?: "Set a pay schedule in Settings first")),
                    ).forEach { (option, text) ->
                        val enabled = option != BudgetCadence.PAY_SCHEDULE || paySchedule != null
                        WidgetOptionRow(!follow && cadence == option, enabled, text.first, text.second) { follow = false; cadence = option }
                    }
                }
                val followPeriod = budgetsPeriod.schedule(paySchedule).periodOn(today)
                if (!follow && cadence != BudgetCadence.PAY_SCHEDULE) StartDay(anchor) { pickedDays = it.toEpochDays() }
                if (!follow) MoneyField(amount, { amount = it; edited = true }, label = { Text("Budget per period") }, modifier = Modifier.fillMaxWidth(),
                    isError = invalid, placeholder = { Text(if (quiet && initial != null) "Keep current amount" else "0.00") },
                    supportingText = {
                        Text(when {
                            invalid -> "Enter an amount above zero."
                            quiet && initial != null -> "Hidden while amounts are hidden. Leave blank to keep it."
                            suggested != null && amount == amountText(suggested) -> "Suggested from your ${money(monthlyCapMinor!!)} ${budgetPeriodAdjective(budgetsPeriod.cadence).lowercase()} cap"
                            else -> "What you plan to spend each period"
                        })
                    })
                Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
                    Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        val shown = if (follow) followPeriod else period
                        Text(if (follow) "${budgetPeriodAdjective(budgetsPeriod.cadence)} · ${shortDate(shown.start)} – ${shortDate(shown.next.minus(1, DateTimeUnit.DAY))}"
                            else periodLabel(cadence, period), style = MaterialTheme.typography.titleMedium.tabular())
                        Text("Starts over on ${weekdayName(shown.next)} ${shortDate(shown.next)}", style = MaterialTheme.typography.bodyMedium.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (follow && !quiet && effectiveCapMinor != null) Text("${money(effectiveCapMinor)} this period",
                            style = MaterialTheme.typography.bodyMedium.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = {
                        if (follow) onSave(BudgetWidgetConfig(budgetsPeriod.cadence, budgetsPeriod.anchor, effectiveCapMinor ?: 0, followBudgets = true))
                        else limit?.let { onSave(BudgetWidgetConfig(cadence, anchor, it)) }
                    }, enabled = if (follow) effectiveCapMinor != null else limit != null) { Text("Save") }
                }
            }
        }
    }
}

@Composable
private fun WidgetOptionRow(selected: Boolean, enabled: Boolean, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, enabled = enabled, role = Role.RadioButton) { onClick() },
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StartDay(anchor: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    ListItem(
        onClick = { picking = true },
        modifier = Modifier.clip(MaterialTheme.shapes.large),
        content = { Text("A day a period starts") },
        supportingContent = { Text("${weekdayName(anchor)} ${shortDate(anchor)}, ${anchor.year} · e.g. a payday") },
    )
    if (picking) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = anchor.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = {
                pickerState.selectedDateMillis?.let { onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date) }
                picking = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = pickerState) } }
    }
}
