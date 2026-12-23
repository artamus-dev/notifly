package ph.notifly.android.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.android.MainActivity
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.model.Goal
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.ui.money

internal const val GOAL_NOTIFICATION_OFFSET = 1 shl 29
internal fun goalNotificationId(goalId: Long) = GOAL_NOTIFICATION_OFFSET + goalId.toInt()
internal const val GOAL_GROUP = "ph.notifly.GOALS"

/** Posts one goal reminder. [locked] (app PIN set) drops the direct action so ledger writes go through the lock; [quiet] hides amounts. */
internal fun postGoalReminder(context: Context, goal: Goal, askMinor: Long, day: LocalDate, quiet: Boolean, locked: Boolean): Boolean {
    if (!notificationChannelEnabled(context, NotificationChannelType.GOAL)) return false
    val id = goalNotificationId(goal.id)
    val builder = goalNotification(context, goal, context.getString(R.string.goal_payday_title, goal.name),
        if (quiet) context.getString(R.string.goal_time_to_set_aside, goal.name) else context.getString(R.string.goal_set_aside_today, money(askMinor)))
    if (!locked) {
        val label = if (quiet) context.getString(R.string.goal_set_aside) else context.getString(R.string.goal_set_aside_amount, money(askMinor))
        builder.addAction(goalAction(context, label, id * 4 + 1, Intent(context, GoalReminderReceiver::class.java)
            .setAction(GoalReminderReceiver.ACTION_SET_ASIDE).putExtra(GoalReminderReceiver.EXTRA_GOAL, goal.id)
            .putExtra(GoalReminderReceiver.EXTRA_DAY, day.toEpochDays()).putExtra(GoalReminderReceiver.EXTRA_AMOUNT, askMinor)))
        builder.addAction(goalAction(context, context.getString(R.string.action_skip), id * 4 + 2, Intent(context, GoalReminderReceiver::class.java)
            .setAction(GoalReminderReceiver.ACTION_SKIP).putExtra(GoalReminderReceiver.EXTRA_GOAL, goal.id)))
    }
    context.getSystemService(NotificationManager::class.java).notify(NotificationChannelType.GOAL.id, id, builder.build())
    return true
}

private fun goalNotification(context: Context, goal: Goal, title: String, text: String): Notification.Builder {
    val channel = NotificationChannelType.GOAL.id
    val id = goalNotificationId(goal.id)
    val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .setAction("ph.notifly.NOTIFICATION.$channel.$id")
        .putExtra(MainActivity.EXTRA_ROUTE, "goal/${goal.id}")
    val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val publicVersion = Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle(context.getString(R.string.goal_public)).build()
    return Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_popup_reminder)
        .setContentTitle(title).setContentText(text)
        .setCategory(Notification.CATEGORY_REMINDER)
        .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
        .setContentIntent(open).setAutoCancel(true).setGroup(GOAL_GROUP)
}

private fun goalAction(context: Context, title: String, requestCode: Int, intent: Intent): Notification.Action {
    val pending = PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    return Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_add), title, pending).build()
}

/** Handles goal reminder actions: set aside, undo, and skip. Writes are refused while a PIN is set. */
internal class GoalReminderReceiver : BroadcastReceiver(), KoinComponent {
    private val goals: GoalRepository by inject()
    private val preferences: AppPreferences by inject()
    private val reporter: ErrorReporter by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { handle(context, intent) }
            catch (e: Exception) { reporter.report(e, ErrorSite.CAPTURE_MAINTENANCE) }
            finally { pending.finish() }
        }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        val goalId = intent.getLongExtra(EXTRA_GOAL, 0L)
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = NotificationChannelType.GOAL.id
        val id = goalNotificationId(goalId)
        if (intent.action == ACTION_SKIP) return manager.cancel(tag, id)
        // A PIN set after posting must stop ledger writes from the notification.
        if (preferences.pinSet.first()) return manager.cancel(tag, id)
        when (intent.action) {
            ACTION_SET_ASIDE -> {
                val goal = goals.byId(goalId) ?: return manager.cancel(tag, id)
                val amount = intent.getLongExtra(EXTRA_AMOUNT, 0L)
                if (amount <= 0L) return manager.cancel(tag, id)
                val day = LocalDate.fromEpochDays(intent.getLongExtra(EXTRA_DAY, 0L))
                val entryId = goals.setAsideFromReminder(goalId, day, amount) ?: return manager.cancel(tag, id)
                val undo = Intent(context, GoalReminderReceiver::class.java).setAction(ACTION_UNDO)
                    .putExtra(EXTRA_GOAL, goalId).putExtra(EXTRA_ENTRY, entryId)
                val quiet = preferences.hideAmounts.first()
                manager.notify(tag, id, goalNotification(context, goal, context.getString(R.string.goal_recorded_title, goal.name),
                    if (quiet) context.getString(R.string.goal_recorded_quiet) else context.getString(R.string.goal_recorded, money(amount)))
                    .addAction(goalAction(context, context.getString(R.string.action_undo), id * 4 + 3, undo))
                    .setTimeoutAfter(10_000).setOnlyAlertOnce(true).build())
            }
            ACTION_UNDO -> {
                val entryId = intent.getLongExtra(EXTRA_ENTRY, 0L)
                goals.observeEntries().first().firstOrNull { it.id == entryId }?.let { goals.deleteEntry(it) }
                manager.cancel(tag, id)
            }
        }
    }

    companion object {
        const val ACTION_SET_ASIDE = "ph.notifly.goal.SET_ASIDE"
        const val ACTION_UNDO = "ph.notifly.goal.UNDO"
        const val ACTION_SKIP = "ph.notifly.goal.SKIP"
        const val EXTRA_GOAL = "goal"
        const val EXTRA_DAY = "day"
        const val EXTRA_AMOUNT = "amount"
        const val EXTRA_ENTRY = "entry"
    }
}
