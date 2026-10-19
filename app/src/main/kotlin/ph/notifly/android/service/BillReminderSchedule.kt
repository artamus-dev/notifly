package ph.notifly.android.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

private const val REMINDER_HOUR = 9
private const val LEGACY_PERIODIC_JOB_ID = 2
private const val CHECK_JOB_ID = 3

/** The first [REMINDER_HOUR]:00 local time strictly after [now]; re-evaluated per day, so DST shifts cannot drift it. */
internal fun nextReminderAt(now: Instant, zone: TimeZone, hour: Int = REMINDER_HOUR): Instant {
    val today = now.toLocalDateTime(zone).date
    val todayAt = today.atTime(hour, 0).toInstant(zone)
    return if (todayAt > now) todayAt else today.plus(1, DateTimeUnit.DAY).atTime(hour, 0).toInstant(zone)
}

/** Arms the next inexact daily alarm (replacing any pending one) and drops the superseded 12-hour periodic job. */
fun scheduleBillReminders(context: Context) {
    context.getSystemService(JobScheduler::class.java).cancel(LEGACY_PERIODIC_JOB_ID)
    val at = nextReminderAt(Clock.System.now(), TimeZone.currentSystemDefault())
    context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(),
        PendingIntent.getBroadcast(context, 0, Intent(context, BillReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
}

/** True once local time is at or after [hour]:00, i.e. today's reminder slot has already passed. */
internal fun reminderSlotPassed(now: Instant, zone: TimeZone, hour: Int = REMINDER_HOUR): Boolean = now.toLocalDateTime(zone).hour >= hour

/** Runs the reminder check now and re-arms the alarm; a check after 9:00 covers a slot this re-arm would otherwise skip (repeats are deduped). */
fun checkAndRescheduleBillReminders(context: Context) {
    if (reminderSlotPassed(Clock.System.now(), TimeZone.currentSystemDefault())) runBillReminderCheck(context)
    scheduleBillReminders(context)
}

private fun runBillReminderCheck(context: Context) {
    context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(CHECK_JOB_ID,
        ComponentName(context, BillReminderService::class.java)).setOverrideDeadline(0).build())
}

/**
 * Runs the reminder check when the daily alarm fires (it carries no action) and re-arms the alarm.
 * A reboot or clock/time-zone change clears or invalidates the alarm, so those re-arm it and, when 9:00 has
 * already passed, also run the check so a slot missed while off or re-timed is not lost (repeats are deduped).
 */
class BillReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val known = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED)
        if (intent.action != null && intent.action !in known) return
        if (intent.action == null) {
            runBillReminderCheck(context)
            scheduleBillReminders(context)
        } else checkAndRescheduleBillReminders(context)
    }
}
