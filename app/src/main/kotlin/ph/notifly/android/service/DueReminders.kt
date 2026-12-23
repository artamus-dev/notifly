package ph.notifly.android.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import ph.notifly.android.R
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.CardDuePayment
import ph.notifly.domain.model.CardOwed
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.currentStatements
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.model.duePayments
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.CardStatementRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.accountBalances
import ph.notifly.ui.billWindowText
import ph.notifly.ui.money
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal enum class DueKind(val code: Char) { BILL('B'), DEBT('D'), CARD('C') }

/** One due payment inside the reminder lead time, with the text its reminder would show today. */
internal data class DueReminder(
    val kind: DueKind, val itemId: Long, val dueOn: LocalDate, val days: Long, val reminded: Boolean,
    val notificationId: Int, val title: String, val text: String, val publicTitle: String, val route: String,
) {
    /** Changes when the payment is paid or its due date moves, so snoozes and actions for the old date lapse. */
    val key: String get() = "${kind.code}:$itemId:${dueOn.toEpochDays()}"
}

internal enum class DueSnooze(@StringRes val label: Int, val action: String) {
    HOUR(R.string.snooze_hour, "ph.notifly.due.SNOOZE_HOUR"),
    TOMORROW(R.string.snooze_tomorrow, "ph.notifly.due.SNOOZE_TOMORROW"),
}

/** "Tomorrow" is only offered before the due date: a payment due today would be overdue by then. */
internal fun snoozeOptions(days: Long): List<DueSnooze> = if (days > 0) DueSnooze.entries else listOf(DueSnooze.HOUR)

internal fun snoozeUntil(option: DueSnooze, now: Instant, zone: TimeZone): Instant = when (option) {
    DueSnooze.HOUR -> now + 1.hours
    DueSnooze.TOMORROW -> now.toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY).atTime(REMINDER_HOUR, 0).toInstant(zone)
}

/**
 * The [candidates] to post now: a first reminder, the due-day reminder after an earlier one, or an ended snooze.
 * Cards get no due-day repeat: a statement is reminded once.
 * An active snooze holds everything for its payment. Soonest due posts first, matching the sort key;
 * the system shade still has the final say over order within the group.
 */
internal fun dueRemindersToPost(candidates: List<DueReminder>, snoozes: Map<String, Long>, dueDaySent: Set<String>,
    nowMillis: Long): List<DueReminder> = candidates.filter { reminder ->
    val until = snoozes[reminder.key]
    if (until != null) until <= nowMillis else !reminder.reminded ||
        (reminder.kind != DueKind.CARD && reminder.days == 0L && reminder.key !in dueDaySent)
}.sortedWith(compareBy<DueReminder> { it.days }.thenBy { it.key })

private fun dueWhen(context: Context, days: Long) = when (days) {
    0L -> context.getString(R.string.due_when_today)
    1L -> context.getString(R.string.due_when_tomorrow)
    else -> context.getString(R.string.due_when_days, days)
}

/** Names an amount only when the bank asked for one: a card with no current statement has just a balance estimate. */
internal fun cardReminderText(context: Context, card: CardDuePayment, quiet: Boolean): String =
    if (quiet || card.owed) context.getString(R.string.due_tap_pay) else context.getString(R.string.due_amount_pay, money(card.amountMinor))

/**
 * Confirmed bills, debt installments and card dues from today through [lead] days, including those already reminded.
 * A billing window counts from its first day. [quiet] omits amounts, and so does a card with no current statement.
 */
internal suspend fun loadDueReminders(context: Context, bills: BillRepository, debts: DebtRepository, transactions: TransactionRepository,
    ledger: LedgerRepository, statementRepo: CardStatementRepository, preferences: AppPreferences,
    today: LocalDate, zone: TimeZone, lead: Int, quiet: Boolean): List<DueReminder> = buildList {
    bills.observeBills().first().filter { it.status == TransactionStatus.CONFIRMED && it.replacedByDebtId == null }.forEach { bill ->
        val due = bill.nextDue ?: return@forEach
        // A billing window reminds from its first day and names the range, not one made-up date.
        val opens = bill.windowStart(due)
        val days = due.toEpochDays() - today.toEpochDays()
        if (opens.toEpochDays() - today.toEpochDays() > lead || days < 0) return@forEach
        val whenText = if (opens < due) context.getString(R.string.due_when_window, billWindowText(opens, due)) else dueWhen(context, days)
        add(DueReminder(DueKind.BILL, bill.id, due, days, bill.remindedFor == due, bill.id.toInt(), context.getString(R.string.due_bill_title, bill.name, whenText),
            if (quiet) context.getString(R.string.due_tap_mark_paid) else context.getString(R.string.due_amount_mark_paid, money(bill.amountMinor)),
            context.getString(R.string.due_bill_public, whenText), "bills"))
    }
    val rows = transactions.observeAll().first()
    val statuses = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), rows, today)
    statuses.forEach { status ->
        val debt = status.debt
        // Paying the card pays a card plan's installment, so the card's own due date is the reminder.
        if (debt.billedToCard) return@forEach
        val due = status.nextDue ?: return@forEach
        val days = due.dueOn.toEpochDays() - today.toEpochDays()
        if (days > lead || days < 0) return@forEach
        val whenText = dueWhen(context, days)
        add(DueReminder(DueKind.DEBT, debt.id, due.dueOn, days, debt.remindedFor == due.dueOn,
            BillReminderService.DEBT_NOTIFICATION_OFFSET + debt.id.toInt(), context.getString(R.string.due_payment_title, debt.name, whenText),
            if (quiet) context.getString(R.string.due_tap_record) else context.getString(R.string.due_amount_record, money(due.amountMinor)),
            context.getString(R.string.due_payment_public, whenText), "debt/${debt.id}"))
    }
    val accounts = ledger.observeAccounts().first()
    val cards = accountBalances(accounts, rows).filter { it.account.type == AccountType.CARD }.map { CardOwed(it.account, it.estimate) }
    val statements = currentStatements(accounts, statementRepo.observeStatements().first(), rows, today, zone).values
    val reminded = preferences.cardRemindersSent.first()
    duePayments(emptyList(), statuses, cards, statements, today).filterIsInstance<CardDuePayment>().forEach { card ->
        val account = card.account
        val days = card.dueOn.toEpochDays() - today.toEpochDays()
        if (days > lead || days < 0) return@forEach
        val whenText = dueWhen(context, days)
        add(DueReminder(DueKind.CARD, account.id, card.dueOn, days, reminded[account.id] == card.dueOn,
            BillReminderService.CARD_NOTIFICATION_OFFSET + account.id.toInt(), context.getString(R.string.due_payment_title, account.name, whenText),
            cardReminderText(context, card, quiet),
            context.getString(R.string.due_card_public, whenText), "bills"))
    }
}

private const val EXTRA_DUE_KEY = "ph.notifly.due.KEY"
private const val EXTRA_NOTIFICATION_ID = "ph.notifly.due.ID"
private const val DUE_GROUP = "ph.notifly.DUE"
private const val DUE_SUMMARY_ID = -13

/** Posts [reminder] grouped and sorted soonest first, with snooze actions that never mark it paid. */
internal fun postDueReminder(context: Context, reminder: DueReminder): Boolean =
    BillReminderService.postReminder(context, reminder.notificationId, reminder.title, reminder.text,
        reminder.publicTitle, reminder.route) { builder ->
        builder.setGroup(DUE_GROUP).setSortKey(reminder.days.toString().padStart(6, '0') + reminder.key)
            .addExtras(Bundle().apply { putString(EXTRA_DUE_KEY, reminder.key) })
        snoozeOptions(reminder.days).forEach { option ->
            val intent = Intent(context, DueSnoozeReceiver::class.java).setAction(option.action)
                .putExtra(EXTRA_DUE_KEY, reminder.key).putExtra(EXTRA_NOTIFICATION_ID, reminder.notificationId)
            val pending = PendingIntent.getBroadcast(context, reminder.notificationId, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_popup_reminder), context.getString(option.label), pending).build())
        }
    }

/** Posted due reminders by key; the test reminder and other untagged notifications carry no key. */
private fun postedDueReminders(context: Context): Map<String, Int> =
    context.getSystemService(NotificationManager::class.java).activeNotifications
        .filter { it.tag == null }
        .mapNotNull { posted -> posted.notification.extras.getString(EXTRA_DUE_KEY)?.let { it to posted.id } }.toMap()

/** Removes posted due reminders whose payment was paid, edited, deleted or became overdue; returns their keys. */
internal fun cancelStaleDueReminders(context: Context, current: Set<String>): Set<String> {
    val manager = context.getSystemService(NotificationManager::class.java)
    return postedDueReminders(context).filterKeys { it !in current }.onEach { (_, id) -> manager.cancel(id) }.keys
}

/**
 * Keeps one silent summary over two or more due reminders. [posted] and [gone] cover changes
 * Android may not list yet, since posting and cancelling are asynchronous.
 */
internal fun refreshDueSummary(context: Context, posted: Set<String> = emptySet(), gone: Set<String> = emptySet()) {
    val count = (postedDueReminders(context).keys + posted - gone).size
    // Cancelling a group summary also cancels its children, so it is only removed once none are left.
    if (count == 0) return context.getSystemService(NotificationManager::class.java).cancel(DUE_SUMMARY_ID)
    if (count < 2) return
    val title = context.getString(R.string.due_summary_title)
    BillReminderService.postReminder(context, DUE_SUMMARY_ID, title, context.getString(R.string.due_summary_text, count),
        title, "bills") { builder ->
        builder.setGroup(DUE_GROUP).setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true).setSortKey("")
    }
}

/**
 * Snoozes a due reminder without touching the ledger, so it also works while app lock is set.
 * A payment no longer due on the same date (paid, edited, deleted or overdue) only clears the notification.
 */
internal class DueSnoozeReceiver : BroadcastReceiver(), KoinComponent {
    private val bills: BillRepository by inject()
    private val debts: DebtRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val statementRepo: CardStatementRepository by inject()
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
        val key = intent.getStringExtra(EXTRA_DUE_KEY) ?: return
        val option = DueSnooze.entries.firstOrNull { it.action == intent.action } ?: return
        context.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0))
        val now = Clock.System.now()
        val zone = TimeZone.currentSystemDefault()
        val lead = preferences.billReminderDays.first()
        val current = lead?.let {
            loadDueReminders(context, bills, debts, transactions, ledger, statementRepo, preferences,
                now.toLocalDateTime(zone).date, zone, it, quiet = true).firstOrNull { reminder -> reminder.key == key }
        }
        if (current != null) {
            // A reminder left in the shade past midnight may now be due today, where "tomorrow" would be overdue.
            val chosen = option.takeIf { it in snoozeOptions(current.days) } ?: DueSnooze.HOUR
            preferences.setDueReminderSnooze(key, snoozeUntil(chosen, now, zone).toEpochMilliseconds())
            armDueSnoozeAlarm(context, preferences.dueReminderSnoozes.first().values, now.toEpochMilliseconds())
        }
        refreshDueSummary(context, gone = setOf(key))
    }
}
