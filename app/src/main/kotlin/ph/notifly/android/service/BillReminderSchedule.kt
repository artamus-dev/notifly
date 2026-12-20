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

internal const val REMINDER_HOUR = 9
private const val LEGACY_PERIODIC_JOB_ID = 2
private const val CHECK_JOB_ID = 3
/** Request codes 0 and 1 are the daily reminder alarms. */
private const val SNOOZE_ALARM_REQUEST = 2

/** The next chosen local time strictly after [now]; recomputed daily so DST cannot drift it. */
internal fun nextReminderAt(now: Instant, zone: TimeZone, hour: Int = REMINDER_HOUR, minute: Int = 0): Instant {
    val today = now.toLocalDateTime(zone).date
    val todayAt = today.atTime(hour, minute).toInstant(zone)
    return if (todayAt > now) todayAt else today.plus(1, DateTimeUnit.DAY).atTime(hour, minute).toInstant(zone)
}

/** Arms the bill and routine inexact daily alarms and drops the superseded 12-hour periodic job. */
fun scheduleBillReminders(context: Context, routineMinuteOfDay: Int = 18 * 60) {
    context.getSystemService(JobScheduler::class.java).cancel(LEGACY_PERIODIC_JOB_ID)
    val now = Clock.System.now()
    val zone = TimeZone.currentSystemDefault()
    listOf(9 * 60, routineMinuteOfDay).forEachIndexed { request, minute ->
        val at = nextReminderAt(now, zone, minute / 60, minute % 60)
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(),
            PendingIntent.getBroadcast(context, request, Intent(context, BillReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }
}

/**
 * Arms one inexact alarm for the earliest snooze ending after [nowMillis], or cancels it when none is left.
 * Ended snoozes wait for the daily check, so a snooze ending before the reminder slot cannot re-fire in a loop.
 */
internal fun armDueSnoozeAlarm(context: Context, snoozeEnds: Collection<Long>, nowMillis: Long) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val pending = PendingIntent.getBroadcast(context, SNOOZE_ALARM_REQUEST, Intent(context, BillReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val next = snoozeEnds.filter { it > nowMillis }.minOrNull()
    if (next == null) alarms.cancel(pending) else alarms.set(AlarmManager.RTC_WAKEUP, next, pending)
}

/** True once local time reaches the chosen reminder slot. */
internal fun reminderSlotPassed(now: Instant, zone: TimeZone, hour: Int = REMINDER_HOUR, minute: Int = 0): Boolean =
    now.toLocalDateTime(zone).let { it.hour * 60 + it.minute >= hour * 60 + minute }

/** Re-arms both alarms and checks for due routines and capture-access problems now (repeats are deduped). */
fun checkAndRescheduleBillReminders(context: Context, routineMinuteOfDay: Int = 18 * 60) {
    scheduleBillReminders(context, routineMinuteOfDay)
    runBillReminderCheck(context)
}

internal fun runBillReminderCheck(context: Context) {
    context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(CHECK_JOB_ID,
        ComponentName(context, BillReminderService::class.java)).setOverrideDeadline(0).build())
}

/**
 * Enqueues a check after an alarm, reboot, or clock/time-zone change. The service reads the saved local
 * time and re-arms both alarms before posting; missed slots can catch up without repeating sent notices.
 */
class BillReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val known = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED)
        if (intent.action != null && intent.action !in known) return
        // The job reads the saved time and re-arms both alarms before doing any notification work.
        runBillReminderCheck(context)
    }
}
