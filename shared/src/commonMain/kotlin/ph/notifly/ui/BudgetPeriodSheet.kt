@file:OptIn(ExperimentalMaterial3Api::class)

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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.PayPeriod
import ph.notifly.domain.model.PaySchedule
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

/** "Jan 1 – Jan 31": [period]'s first and last day. */
internal fun periodRange(period: PayPeriod) = "${shortDate(period.start)} – ${shortDate(period.next.minus(1, DateTimeUnit.DAY))}"

/** Reviews moving every budget to a new period; nothing is saved until the confirm button. */
@Composable
internal fun BudgetPeriodSheet(model: BudgetsModel, current: BudgetPeriod, paySchedule: PaySchedule?, hidden: Boolean, onDismiss: () -> Unit) {
    val today = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
    var cadence by rememberSaveable { mutableStateOf(current.cadence) }
    var pickedAnchor by rememberSaveable { mutableStateOf<String?>(null) }
    var convert by rememberSaveable { mutableStateOf(true) }
    var startFresh by rememberSaveable { mutableStateOf(false) }
    // Until a day is picked, the current anchor stays for its own cadence; others start on Monday or the 1st.
    fun anchorFor(option: BudgetCadence): LocalDate = pickedAnchor?.let(LocalDate::parse)
        ?: if (option == current.cadence && option != BudgetCadence.PAY_SCHEDULE) current.anchor
        else if (option == BudgetCadence.MONTHLY) LocalDate(today.year, today.month, 1)
        else today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    val anchor = if (cadence == BudgetCadence.PAY_SCHEDULE) current.anchor else anchorFor(cadence)
    val period = BudgetPeriod(cadence, anchor)
    val unchanged = cadence == current.cadence && when (cadence) {
        BudgetCadence.PAY_SCHEDULE -> true
        BudgetCadence.MONTHLY -> anchor.day == current.anchor.day
        BudgetCadence.WEEKLY -> current.anchor.daysUntil(anchor) % 7 == 0
        BudgetCadence.FORTNIGHTLY -> current.anchor.daysUntil(anchor) % 14 == 0
    }
    val request = PeriodRequest(period, convert, startFresh).takeUnless { unchanged }
    LaunchedEffect(request) { model.requestPeriod(request) }
    DisposableEffect(Unit) { onDispose { model.requestPeriod(null) } }
    val plan = model.periodPreview.collectAsState().value?.takeIf { it.request == request }
    val busy by model.busy.collectAsState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    // The preview and confirm button sit below the fold, so the sheet opens fully like the filter sheet.
    FoldAwareBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text("Budget period", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Column(Modifier.selectableGroup()) {
                listOf(BudgetCadence.MONTHLY, BudgetCadence.WEEKLY, BudgetCadence.FORTNIGHTLY, BudgetCadence.PAY_SCHEDULE).forEach { option ->
                    val enabled = option != BudgetCadence.PAY_SCHEDULE || paySchedule != null
                    val detail = when (option) {
                        BudgetCadence.MONTHLY -> "From the ${dayLabel(anchorFor(option).day)}"
                        BudgetCadence.WEEKLY -> "Every ${weekdayName(anchorFor(option))}"
                        BudgetCadence.FORTNIGHTLY -> "Every other ${weekdayName(anchorFor(option))}"
                        BudgetCadence.PAY_SCHEDULE -> paySchedule?.let(::paySummary) ?: "Set a pay schedule in Settings first"
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .selectable(cadence == option, enabled = enabled, role = Role.RadioButton) { cadence = option },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = cadence == option, onClick = null, enabled = enabled)
                        Column(Modifier.padding(start = Space.sm)) {
                            Text(budgetPeriodAdjective(option), style = MaterialTheme.typography.bodyLarge,
                                color = if (enabled) MaterialTheme.colorScheme.onSurface else muted)
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
            }
            if (cadence != BudgetCadence.PAY_SCHEDULE) StartDay(anchor) { pickedAnchor = it.toString() }
            SettingsGroup {
                SettingsRow("Convert limits", "Keep the same yearly amount at the new length", checked = convert, onCheckedChange = { convert = it })
                SettingsRow("Start fresh", "Drop all carry-over", checked = startFresh, onCheckedChange = { startFresh = it })
            }
            plan?.let { p ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text("New period · ${periodRange(p.current)}", style = MaterialTheme.typography.titleSmall.tabular())
                    p.rows.forEach { row ->
                        Column(Modifier.fillMaxWidth()) {
                            Text(row.name, style = MaterialTheme.typography.bodyLarge)
                            if (hidden) Text("Amount hidden", style = MaterialTheme.typography.bodySmall, color = muted)
                            else {
                                Text("${money(row.oldLimitMinor)} → ${money(row.newLimitMinor)}", style = MaterialTheme.typography.bodyMedium.tabular(), color = muted)
                                if (row.carryMinor != 0L) Text(
                                    if (row.carryMinor > 0) "${money(row.carryMinor)} carried over" else "${money(-row.carryMinor)} overspending carried",
                                    style = MaterialTheme.typography.bodySmall.tabular(), color = muted)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { request?.let { model.changePeriod(it, plan); onDismiss() } }, enabled = plan != null && !busy) {
                    Text("Change budget period")
                }
            }
        }
    }
}
