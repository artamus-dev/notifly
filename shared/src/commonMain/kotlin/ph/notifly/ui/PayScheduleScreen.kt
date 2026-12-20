package ph.notifly.ui

import androidx.compose.foundation.clickable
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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.WeekendRule
import ph.notifly.domain.model.exceptionRange
import ph.notifly.domain.model.scheduledPaydays
import ph.notifly.domain.model.usualPayday
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

/** Settings subtitle and Insights copy for a schedule: "Every other Monday", "15th and last day", or "Not set". */
internal fun paySummary(schedule: PaySchedule?): String = when (schedule) {
    null -> "Not set"
    is PaySchedule.EveryWeeks -> "${if (schedule.weeks == 1) "Every" else "Every other"} ${weekdayName(schedule.anchor)}"
    is PaySchedule.MonthDays -> schedule.days.joinToString(" and ") { dayLabel(it) }.replaceFirstChar { it.uppercase() }
}

internal fun weekdayName(date: LocalDate) = date.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }

/** 31 is the last day of the month, whatever its length. */
internal fun dayLabel(day: Int): String {
    if (day == 31) return "last day"
    val suffix = when {
        day in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }
    return "$day$suffix"
}

@Composable
fun PayScheduleScreen(model: PayScheduleModel) {
    val draft = model.draft
    val saved by model.saved.collectAsState()
    val schedule = draft.toSchedule()
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    StickyActionScaffold(actions = {
        Button(onClick = { model.save() }, enabled = schedule != null, modifier = Modifier.fillMaxWidth()) { Text("Save schedule") }
    }, topBarAction = {
        TextButton(onClick = { model.save() }, enabled = schedule != null) { Text("Save schedule") }
    }) { contentModifier ->
    Column(contentModifier.verticalScroll(rememberScrollState()).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Text("Once a schedule is set, Stats can show your current pay period.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            PayCadence.entries.forEachIndexed { index, cadence ->
                SegmentedButton(
                    selected = draft.cadence == cadence,
                    onClick = { model.update { copy(cadence = cadence) } },
                    shape = SegmentedButtonDefaults.itemShape(index, PayCadence.entries.size),
                    label = { Text(when (cadence) {
                        PayCadence.WEEKLY -> "Weekly"
                        PayCadence.BIWEEKLY -> "Biweekly"
                        PayCadence.MONTHLY -> "Monthly"
                    }) },
                )
            }
        }
        if (draft.cadence == PayCadence.MONTHLY) MonthlyDays(draft) { model.update(it) }
        else WeeklyAnchor(draft, today) { model.update(it) }
        WeekendOptions(draft.weekend) { rule -> model.update { copy(weekend = rule) } }
        PreviewCard(draft, schedule, today) { model.update(it) }
        if (saved != null) TextButton(onClick = { model.remove() },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove schedule") }
    }
    }
}

@Composable
private fun WeeklyAnchor(draft: PayScheduleDraft, today: LocalDate, change: (PayScheduleDraft.() -> PayScheduleDraft) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val anchor = draft.anchor
    val every = if (draft.cadence == PayCadence.BIWEEKLY) "Every other" else "Every"
    ListItem(
        onClick = { picking = true },
        modifier = Modifier.clip(MaterialTheme.shapes.large),
        content = { Text("A recent payday") },
        supportingContent = { Text(anchor?.let { "$every ${weekdayName(it)} · last paid ${shortDate(it)}" } ?: "Pick a date you were paid") },
    )
    if (picking) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (anchor ?: today).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            selectableDates = NotAfter(today.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()),
        )
        DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = {
                pickerState.selectedDateMillis?.let { ms ->
                    change { copy(anchor = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                }
                picking = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = pickerState) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthlyDays(draft: PayScheduleDraft, change: (PayScheduleDraft.() -> PayScheduleDraft) -> Unit) {
    val presets = listOf(Triple("15th & 30th", 15, 30), Triple("15th & last day", 15, 31), Triple("Last day", 31, null))
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            presets.forEach { (label, first, second) ->
                FilterChip(
                    selected = draft.firstDay == first && draft.secondDay == second,
                    onClick = { change { copy(firstDay = first, secondDay = second) } },
                    label = { Text(label) },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            DayMenu("First", draft.firstDay, (1..30).toList() + 31, Modifier.weight(1f), { if (it == 31) "Last day" else dayLabel(it) }) { day ->
                change { copy(firstDay = day) }
            }
            DayMenu("Second", draft.secondDay, listOf<Int?>(null) + (1..31).toList(), Modifier.weight(1f), { if (it == null) "None" else dayLabel(it) }) { day ->
                change { copy(secondDay = day) }
            }
        }
    }
}

@Composable
private fun <T> DayMenu(label: String, value: T, options: List<T>, modifier: Modifier, text: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("$label: ${text(value)}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) }, onClick = { open = false; onPick(option) })
            }
        }
    }
}

@Composable
private fun WeekendOptions(selected: WeekendRule, onPick: (WeekendRule) -> Unit) {
    Column(Modifier.selectableGroup()) {
        Text("When the payday lands on a weekend", style = MaterialTheme.typography.titleSmall)
        listOf(
            WeekendRule.FRIDAY_BEFORE to "Paid the Friday before",
            WeekendRule.MONDAY_AFTER to "Paid the Monday after",
            WeekendRule.AS_SCHEDULED to "On the date anyway",
        ).forEach { (rule, label) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected == rule, onClick = { onPick(rule) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == rule, onClick = null)
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.sm))
            }
        }
    }
}

/**
 * The next four paydays. A payday moved off a weekend or by a payday exception names the date it was scheduled for;
 * tapping a payday sets or clears its exception in the draft, which takes effect on save.
 */
@Composable
private fun PreviewCard(draft: PayScheduleDraft, schedule: PaySchedule?, today: LocalDate,
                        change: (PayScheduleDraft.() -> PayScheduleDraft) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Next paydays", style = MaterialTheme.typography.titleMedium)
            if (schedule == null) {
                Text("Pick a payday to see the next few here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                // A payday exception moved before today stays listed while its scheduled date is still ahead, so it can be moved back.
                schedule.scheduledPaydays(today.minus(31, DateTimeUnit.DAY), today.plus(120, DateTimeUnit.DAY))
                    .filter { (scheduled, day) -> day >= today || (scheduled >= today && scheduled in schedule.exceptions) }
                    .take(4)
                    .forEach { (scheduled, day) ->
                        val note = when {
                            scheduled in schedule.exceptions -> " · changed from ${weekdayName(scheduled)} ${shortDate(scheduled)}"
                            day != scheduled -> " · moved from ${weekdayName(scheduled)} ${shortDate(scheduled)}"
                            else -> ""
                        }
                        // A payday with nowhere to move, such as two weekend dates paid on one Friday, is not tappable.
                        val movable = schedule.exceptionRange(scheduled) != null
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(enabled = movable, onClickLabel = "Change payday", role = Role.Button) { editing = scheduled.toString() },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${weekdayName(day)} ${shortDate(day)}$note", style = MaterialTheme.typography.bodyMedium.tabular())
                        }
                    }
                Text("Paid on another day, like before a holiday? Tap that payday to change it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val dropped = draft.exceptions.size - schedule.exceptions.size
                if (dropped > 0) {
                    Text(if (dropped == 1) "1 changed payday no longer fits this schedule. Saving removes it."
                        else "$dropped changed paydays no longer fit this schedule. Saving removes them.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    val scheduled = editing?.let(LocalDate::parse)
    val range = scheduled?.let { schedule?.exceptionRange(it) }
    if (schedule != null && scheduled != null && range != null) {
        PaydayExceptionDialog(schedule, scheduled, range, onDismiss = { editing = null }) { date ->
            val usual = schedule.usualPayday(scheduled)
            change { copy(exceptions = if (date == null || date == usual) exceptions - scheduled else exceptions + (scheduled to date)) }
            editing = null
        }
    }
}

/** Picks the date one payday actually arrives, limited to the days between the paydays around it; null clears the exception. */
@Composable
private fun PaydayExceptionDialog(schedule: PaySchedule, scheduled: LocalDate, range: ClosedRange<LocalDate>,
                                  onDismiss: () -> Unit, onPick: (LocalDate?) -> Unit) {
    fun LocalDate.millis() = atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val current = schedule.exceptions[scheduled] ?: schedule.usualPayday(scheduled)
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = current.millis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in range.start.millis()..range.endInclusive.millis()
            override fun isSelectableYear(year: Int) = year in range.start.year..range.endInclusive.year
        },
    )
    DatePickerDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = {
            pickerState.selectedDateMillis?.let { onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date) } ?: onDismiss()
        }) { Text("Move payday") } },
        dismissButton = {
            Row {
                if (scheduled in schedule.exceptions) TextButton(onClick = { onPick(null) }) { Text("Use scheduled date") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }) {
        PickerTypography {
            DatePicker(state = pickerState, title = {
                Text("Paid on a different day", Modifier.padding(start = Space.xxl, end = Space.md, top = Space.lg))
            })
        }
    }
}
