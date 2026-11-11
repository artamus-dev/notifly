@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.tabular
import kotlin.time.Clock
import kotlin.time.Instant

private val WideButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

@Composable
fun GoalEditorScreen(model: GoalEditorModel) {
    ReadContent(model, Modifier.fillMaxSize()) { GoalEditorContent(model) }
}

@Composable
private fun GoalEditorContent(model: GoalEditorModel) {
    val s by model.state.collectAsState()
    var showDate by rememberSaveable { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    val targetFocus = remember { FocusRequester() }
    val deadlineFocus = remember { FocusRequester() }
    val perCadenceFocus = remember { FocusRequester() }
    val savedFocus = remember { FocusRequester() }
    LaunchedEffect(s.nameError, s.targetError, s.deadlineError, s.perCadenceError, s.savedError) {
        when {
            s.nameError != null -> nameFocus.requestFocus()
            s.targetError != null -> targetFocus.requestFocus()
            s.deadlineError != null -> deadlineFocus.requestFocus()
            s.perCadenceError != null -> perCadenceFocus.requestFocus()
            s.savedError != null -> savedFocus.requestFocus()
        }
    }
    if (!s.loaded) return
    val today = today()
    val todayMillis = today.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val preview = s.preview(today)
    StickyActionScaffold(actions = {
        Button(onClick = model::save, enabled = !s.saving, modifier = WideButton) { Text("Save goal") }
    }, topBarAction = { TextButton(onClick = model::save, enabled = !s.saving) { Text("Save goal") } }) { contentModifier ->
        Column(contentModifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(s.name, { v -> model.edit { copy(name = v) } }, label = { Text("What are you saving for?") }, singleLine = true,
                isError = s.nameError != null, supportingText = { Text(s.nameError ?: "${s.name.length}/40") },
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus))
            MoneyField(s.target, { v -> model.edit { copy(target = v) } }, label = { Text("Target amount") }, isError = s.targetError != null,
                supportingText = s.targetError?.let { { Text(it) } }, placeholder = { Text("0.00") },
                modifier = Modifier.fillMaxWidth().focusRequester(targetFocus))
            Segments(listOf("By date", "By amount"), s.plan.ordinal) { i -> model.edit { copy(plan = GoalPlan.entries[i]) } }
            if (s.plan == GoalPlan.BY_DATE) {
                OutlinedTextField(s.deadline?.let { "${shortDate(it)} ${it.year}" } ?: "Choose a date", {}, readOnly = true, label = { Text("Deadline") },
                    isError = s.deadlineError != null, supportingText = s.deadlineError?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth().focusRequester(deadlineFocus),
                    trailingIcon = { IconTooltip("Choose date") { IconButton(onClick = { showDate = true }) {
                        Icon(painterResource(Res.drawable.symbol_calendar_today), "Choose date") } } })
            } else {
                MoneyField(s.perCadence, { v -> model.edit { copy(perCadence = v) } },
                    label = { Text(if (s.cadence == GoalCadence.EVERY_PAYDAY) "How much can you set aside each payday?" else "How much can you set aside each month?") },
                    isError = s.perCadenceError != null, supportingText = s.perCadenceError?.let { { Text(it) } }, placeholder = { Text("0.00") },
                    modifier = Modifier.fillMaxWidth().focusRequester(perCadenceFocus))
            }
            if (s.cadenceMatters) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Segments(listOf("Every payday", "Once a month"), s.cadence.ordinal) { i -> model.edit { copy(cadence = GoalCadence.entries[i]) } }
                Text("Once a month uses the month's first payday.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (s.existing == null) MoneyField(s.alreadySaved, { v -> model.edit { copy(alreadySaved = v) } }, label = { Text("Already set aside (optional)") },
                isError = s.savedError != null, supportingText = s.savedError?.let { { Text(it) } }, placeholder = { Text("0.00") },
                modifier = Modifier.fillMaxWidth().focusRequester(savedFocus))
            ChoiceField("Kept in (optional)", s.accountId?.let { s.accounts[it] } ?: "Not set", listOf<Long?>(null) + s.accounts.keys,
                emptyLabel = "accounts", label = { id -> id?.let { s.accounts[it] } ?: "Not set" }) { id -> model.edit { copy(accountId = id) } }
            GoalPhotoField(s, model)
            SettingsRow("Remind me on payday", "A notification on each payday with the amount to set aside.", checked = s.remind,
                onCheckedChange = { v -> model.edit { copy(remind = v) } })
            GoalEstimateCard(s, preview, model)
        }
    }
    if (showDate) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = s.deadline?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis > todayMillis
            })
        DatePickerDialog(onDismissRequest = { showDate = false },
            confirmButton = { TextButton(onClick = {
                pickerState.selectedDateMillis?.let { ms -> model.edit { copy(deadline = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) } }
                showDate = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = pickerState) } }
    }
}

@Composable
private fun GoalPhotoField(s: GoalEditorState, model: GoalEditorModel) {
    val pickPhoto = rememberPhotoPicker(model::photoPicked)
    val bitmap = rememberGoalPhoto(s.photo)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cover photo", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.photo == null) {
            OutlinedButton(onClick = pickPhoto, modifier = WideButton) { Text("Add photo") }
        } else {
            bitmap?.let { GoalPhotoBanner(it, s.name.ifBlank { "Goal" }) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = pickPhoto, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Change") }
                TextButton(onClick = model::removePhoto, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun GoalEstimateCard(s: GoalEditorState, preview: GoalStatus?, model: GoalEditorModel) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                s.schedule == null -> {
                    Text("Set your pay schedule first so goals know your paydays.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { model.navigate("pay-schedule") }) { Text("Set pay schedule") }
                }
                preview == null -> Text("Fill in the target and plan to see your estimate.", style = MaterialTheme.typography.bodyMedium, color = muted)
                else -> {
                    val (headline, lines) = preview.estimate(s.cadence)
                    AnimatedContent(headline, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "goalEstimate") { text ->
                        Text(text, style = MaterialTheme.typography.titleLarge.tabular())
                    }
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = muted) }
                }
            }
        }
    }
}

private fun GoalStatus.estimate(cadence: GoalCadence): Pair<String, List<String>> {
    val perPayday = cadence == GoalCadence.EVERY_PAYDAY
    val unit = if (perPayday) "per payday" else "per month"
    val other = if (perPayday) "per month" else "per payday"
    val equivalent = monthlyEquivalentMinor?.let { "≈ ${money(it)} $other" }
    val ask = askMinor
    val finish = finishOn
    return when {
        state == GoalState.REACHED -> "Already reached — nice." to emptyList()
        state == GoalState.PAUSED -> "Paused. Resume the goal to see its estimate." to emptyList()
        state == GoalState.OVERDUE -> "No paydays before this date." to emptyList()
        ask != null && goal.plan == GoalPlan.BY_DATE -> {
            val timing = goal.deadline?.let { "${daysLeft.size} ${if (perPayday) "paydays" else "months"} until ${shortDate(it)}" }
            "${money(ask)} $unit" to listOfNotNull(equivalent, timing)
        }
        finish == null -> "Over 50 years at this amount. Try a bigger amount." to emptyList()
        else -> "Done by ${shortDate(finish)} ${finish.year}" to listOfNotNull(equivalent)
    }
}
