@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ph.notifly.domain.model.NotificationSettings
import ph.notifly.domain.model.RawCapture
import ph.notifly.ui.theme.Space

/** Settings-list subtitle: blocked state, how many of the nine notification types are on, and the daily time when it applies. */
internal fun notificationSummary(billReminderDays: Int?, settings: NotificationSettings, allowed: Boolean, is24Hour: Boolean = true): String {
    val on = listOf(billReminderDays != null, settings.reviewReminders, settings.goalReminders, settings.captureActions, settings.captureAlerts,
        settings.budgetAlerts, settings.weeklySummary, settings.backupReminders, settings.logExpiryReminders).count { it }
    val time = formatTime("${settings.minuteOfDay / 60}:${settings.minuteOfDay % 60}", is24Hour)
    // Only routine review, log expiry, budget and summary notifications use the chosen time; bills and goals keep a fixed hour.
    val timed = settings.reviewReminders || settings.logExpiryReminders || settings.budgetAlerts || settings.weeklySummary
    return when {
        !allowed -> "Blocked in Android settings · $on of 9 on"
        on == 0 -> "All off"
        timed -> "$on of 9 on · Daily at $time"
        else -> "$on of 9 on"
    }
}

/** Reminder and alert controls, opened from the single Notifications row in Settings. */
@Composable
internal fun NotificationSettingsScreen(
    model: SettingsModel,
    allowed: Boolean,
    requestPermission: () -> Unit,
    sendTestReminder: () -> Unit,
    demo: Boolean = false,
) {
    val s by model.state.collectAsState()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = Space.lg),
        contentPadding = PaddingValues(vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xxl),
    ) {
        item {
            SettingsGroup {
                if (!allowed) SettingsRow(
                    "Notifications blocked",
                    if (demo) "Switch off demo mode to change notification settings" else "Allow notifications in Android settings",
                    onClick = if (demo) null else requestPermission,
                )
                BillReminderRow(s.billReminderDays, allowed, requestPermission, model::billReminders)
                NotificationSettingsRows(s.notifications, allowed, requestPermission,
                    model::reviewReminders, model::goalReminders, model::captureAlerts, model::captureActions, model::budgetAlerts, model::weeklySummary, model::backupReminders,
                    model::notificationTime, model::budgetAlertPercent, model::summaryDay, model::logExpiryReminders)
            }
        }
        item {
            SettingsGroup {
                SettingsRow(
                    "Android notification settings",
                    if (demo) "Switch off demo mode to open Android notification settings" else "Control sound, vibration and each notification channel",
                    onClick = if (demo) null else requestPermission,
                )
                SettingsRow(
                    "Send test reminder",
                    if (demo) "Switch off demo mode to send a test reminder"
                    else "Posts a sample bill reminder. Do Not Disturb or a silent ringer can still mute it.",
                    onClick = if (demo) null else sendTestReminder,
                )
            }
        }
    }
}

@Composable
internal fun NotificationSettingsRows(
    settings: NotificationSettings, allowed: Boolean, requestPermission: () -> Unit,
    review: (Boolean) -> Unit, goal: (Boolean) -> Unit, capture: (Boolean) -> Unit, captureActions: (Boolean) -> Unit, budget: (Boolean) -> Unit, summary: (Boolean) -> Unit, backup: (Boolean) -> Unit,
    time: (Int) -> Unit, threshold: (Int) -> Unit, day: (Int) -> Unit, logExpiry: (Boolean) -> Unit,
) {
    fun enable(action: (Boolean) -> Unit): (Boolean) -> Unit = { on ->
        if (on && !allowed) requestPermission()
        action(on)
    }
    SettingsRow("Review reminders", "A daily reminder when transactions need review or an account",
        checked = settings.reviewReminders, onCheckedChange = enable(review))
    SettingsRow("Log expiry reminders", "When $LOG_EXPIRY_MIN_ITEMS or more items in review lose their log entries within ${RawCapture.EXPIRY_NOTICE_DAYS} days",
        checked = settings.logExpiryReminders, onCheckedChange = enable(logExpiry))
    SettingsRow("Goal reminders", "On paydays, a reminder to set aside money for each savings goal",
        checked = settings.goalReminders, onCheckedChange = enable(goal))
    SettingsRow("Capture notifications", "Review new drafts as they arrive. Confirm eligible drafts when amounts are visible.",
        checked = settings.captureActions, onCheckedChange = enable(captureActions))
    SettingsRow("Capture alerts", "Alert once when notification access is off for allowed apps; checked periodically",
        checked = settings.captureAlerts, onCheckedChange = enable(capture))
    SettingsRow("Budget alerts", "Overall, category and group budgets · confirmed spending only",
        checked = settings.budgetAlerts, onCheckedChange = enable(budget))
    if (settings.budgetAlerts) NotificationChoiceRow("Budget threshold", settings.budgetPercent,
        listOf(80, 90, 100).let { if (settings.budgetPercent in it) it else it + settings.budgetPercent }, { "$it%" }, threshold)
    SettingsRow("Weekly summary", "Last completed week's recorded spending and outstanding reviews",
        checked = settings.weeklySummary, onCheckedChange = enable(summary))
    if (settings.weeklySummary) NotificationChoiceRow("Summary day", settings.summaryDay, (1..7).toList(),
        { listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")[it - 1] }, day)
    SettingsRow("Backup reminders", "Remind once after 30 days without a backup",
        checked = settings.backupReminders, onCheckedChange = enable(backup))
    var showTime by remember { mutableStateOf(false) }
    val is24Hour = is24HourClock()
    val timeText = formatTime("${settings.minuteOfDay / 60}:${settings.minuteOfDay % 60}", is24Hour)
    SettingsRow("Daily notification time", "$timeText · Up to one review, budget or summary notification per day. Android may deliver later.",
        onClick = { showTime = true })
    if (showTime) {
        val picker = rememberTimePickerState(settings.minuteOfDay / 60, settings.minuteOfDay % 60, is24Hour = is24Hour)
        TimePickerDialog(onDismissRequest = { showTime = false }, title = { Text("Daily notification time") },
            confirmButton = { TextButton(onClick = { time(picker.hour * 60 + picker.minute); showTime = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
        ) { TimeInput(picker) }
    }
}

@Composable
private fun NotificationChoiceRow(title: String, value: Int, options: List<Int>, label: (Int) -> String, choose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingsRow(title, label(value), onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) },
        text = { Column(Modifier.selectableGroup()) {
            options.forEach { option ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(value == option, role = Role.RadioButton,
                    onClick = { choose(option); open = false }), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == option, onClick = null)
                    Text(label(option), Modifier.padding(start = 16.dp))
                }
            }
        } }, confirmButton = {}, dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
}
