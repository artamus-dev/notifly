package ph.notifly.android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import ph.notifly.android.R

internal enum class NotificationChannelType(val id: String, @StringRes val title: Int, @StringRes val detail: Int, val importance: Int) {
    // Preserve the existing ID and the user's sound/blocking choices.
    DUE("reminders_v2", R.string.channel_due_name, R.string.channel_due_detail, NotificationManager.IMPORTANCE_HIGH),
    CAPTURED("captured_transactions", R.string.channel_captured_name, R.string.channel_captured_detail, NotificationManager.IMPORTANCE_DEFAULT),
    REVIEW("review_reminders", R.string.channel_review_name, R.string.channel_review_detail, NotificationManager.IMPORTANCE_LOW),
    GOAL("goal_reminders", R.string.channel_goal_name, R.string.channel_goal_detail, NotificationManager.IMPORTANCE_DEFAULT),
    CAPTURE("capture_alerts", R.string.channel_capture_name, R.string.channel_capture_detail, NotificationManager.IMPORTANCE_DEFAULT),
    BUDGET("budget_alerts", R.string.channel_budget_name, R.string.channel_budget_detail, NotificationManager.IMPORTANCE_LOW),
    SUMMARY("weekly_summaries", R.string.channel_summary_name, R.string.channel_summary_detail, NotificationManager.IMPORTANCE_LOW),
    BACKUP("backup_reminders", R.string.channel_backup_name, R.string.channel_backup_detail, NotificationManager.IMPORTANCE_LOW),
}

internal fun createNotificationChannels(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.deleteNotificationChannel("bill_reminders")
    manager.createNotificationChannels(NotificationChannelType.entries.map { type ->
        NotificationChannel(type.id, context.getString(type.title), type.importance).apply {
            description = context.getString(type.detail)
            enableVibration(type == NotificationChannelType.DUE || type == NotificationChannelType.CAPTURE)
        }
    })
}

internal fun notificationChannelEnabled(context: Context, type: NotificationChannelType): Boolean =
    BillReminderService.canPostReminders(context) &&
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(type.id)?.importance != NotificationManager.IMPORTANCE_NONE
