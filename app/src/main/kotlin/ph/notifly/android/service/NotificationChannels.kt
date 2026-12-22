package ph.notifly.android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

internal enum class NotificationChannelType(val id: String, val title: String, val detail: String, val importance: Int) {
    // Preserve the existing ID and the user's sound/blocking choices.
    DUE("reminders_v2", "Bill, debt and card reminders", "Bill, debt and card due dates", NotificationManager.IMPORTANCE_HIGH),
    CAPTURED("captured_transactions", "Captured transactions", "New transactions awaiting review", NotificationManager.IMPORTANCE_DEFAULT),
    REVIEW("review_reminders", "Review reminders", "Transactions waiting for review", NotificationManager.IMPORTANCE_LOW),
    GOAL("goal_reminders", "Goal reminders", "Payday reminders to set aside money for savings goals", NotificationManager.IMPORTANCE_DEFAULT),
    CAPTURE("capture_alerts", "Capture alerts", "Detected loss of notification access", NotificationManager.IMPORTANCE_DEFAULT),
    BUDGET("budget_alerts", "Budget alerts", "Confirmed spending reaching a budget threshold", NotificationManager.IMPORTANCE_LOW),
    SUMMARY("weekly_summaries", "Weekly summaries", "Weekly recorded spending and outstanding reviews", NotificationManager.IMPORTANCE_LOW),
    BACKUP("backup_reminders", "Backup reminders", "30 days without a saved backup file, or a weekly backup that failed", NotificationManager.IMPORTANCE_LOW),
}

internal fun createNotificationChannels(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.deleteNotificationChannel("bill_reminders")
    manager.createNotificationChannels(NotificationChannelType.entries.map { type ->
        NotificationChannel(type.id, type.title, type.importance).apply {
            description = type.detail
            enableVibration(type == NotificationChannelType.DUE || type == NotificationChannelType.CAPTURE)
        }
    })
}

internal fun notificationChannelEnabled(context: Context, type: NotificationChannelType): Boolean =
    BillReminderService.canPostReminders(context) &&
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(type.id)?.importance != NotificationManager.IMPORTANCE_NONE
