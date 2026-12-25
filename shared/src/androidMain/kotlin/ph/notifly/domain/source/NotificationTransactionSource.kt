package ph.notifly.domain.source

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.domain.model.CAPTURE_FAILED_PREFIX
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.notificationHasBlockedSender
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.diagnostics.TransactionMetrics
import ph.notifly.domain.diagnostics.parseMetricReason
import kotlin.time.Clock
import kotlinx.datetime.toLocalDateTime
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class NotificationTransactionSource(
    private val context: Context,
    private val captures: CaptureRepository,
    private val allowList: ph.notifly.domain.repository.AllowListRepository,
    private val parser: ModelNotificationParser,
    private val ledger: ph.notifly.domain.repository.LedgerRepository,
    private val billParser: ph.notifly.data.parser.BillReminderParser,
    private val statementParser: ph.notifly.data.parser.CardStatementParser,
    private val transactions: ph.notifly.domain.repository.TransactionRepository,
    private val metrics: TransactionMetrics = TransactionMetrics.None,
    private val packageLastUpdateTimeMillis: Long = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime,
) : TransactionSource {
    override val id = "android.notification-listener"
    private val mutableConnection = MutableStateFlow("Disconnected")
    override val connection = mutableConnection.asStateFlow()
    override fun isAvailable(): Boolean = Settings.Secure.getString(
        context.contentResolver, "enabled_notification_listeners",
    ).orEmpty().split(':').mapNotNull(ComponentName::unflattenFromString).any {
        it.packageName == context.packageName
    }
    override fun observe() = captures.observeLog()
        .let { flow -> kotlinx.coroutines.flow.flow { flow.collect { rows -> rows.firstOrNull()?.let { emit(it) } } } }
    /**
     * Records nonblank notifications from allowed packages, purging expired captures first.
     * Rejected packages cause no write, log entry or content read. Parsed drafts remain awaiting review;
     * the repository may merge matching transfer legs. Only a new capture increments the app's count.
     * Bill reminders are logged and proposed as one-time bills awaiting review before transaction parsing;
     * matching reminder captures do not become transaction drafts.
     * A card statement notice comes first of all: it proposes a statement draft for the one card it names, or is only
     * logged when the app's linked cards leave that unclear. With no linked card it is treated like any other notice.
     * App-label lookup failures fall back to the package name; content, parser, and storage failures propagate.
     */
    override suspend fun capture(event: NotificationEvent) = capture(event) {}

    suspend fun capture(event: NotificationEvent, onParsed: suspend (Long) -> Unit) {
        if (!allowList.isAllowed(event.sourceApp)) {
            return
        }
        ledger.initialize()
        captures.purgeExpired()
        val blockedSenders = allowList.blockedSenderLabels(event.sourceApp)
        if (blockedSenders.isNotEmpty() && notificationHasBlockedSender(event.readSenderLabels(), blockedSenders)) {
            return
        }
        val sourceAppLabel = runCatching {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(event.sourceApp, 0),
            ).toString()
        }.getOrDefault(event.sourceApp)
        val content = event.readContent()
        val body = listOf(content.title, content.text).filter { it.isNotBlank() }.joinToString(" — ")
        if (body.isBlank()) return
        val identifiers = ph.notifly.data.parser.NotificationIdentifiers.extract(body)
        val now = Clock.System.now()
        val legacyFingerprint = digest("${event.key}\u0000$body")
        if (event.postedAtMillis > 0 && event.postedAtMillis < packageLastUpdateTimeMillis && captures.hasReceipt(legacyFingerprint)) return
        // A replay on reconnect re-delivers old notifications; they happened when they were posted, and are captured now.
        val occurredAt = event.occurredAt(now)
        val fingerprint = digest("${event.key}\u0000${event.postedAtMillis}\u0000$body")
        // Before the model parser: it would class a due notice as "other" and drop it. Relative to when it was posted.
        val today = kotlinx.datetime.TimeZone.currentSystemDefault().let { occurredAt.toLocalDateTime(it).date }
        statementParser.parse(body, today)?.let { notice ->
            val accounts = ledger.observeAccounts().first()
            val card = ph.notifly.domain.model.resolveStatementCard(accounts, event.sourceApp, body)
            fun log(reason: String) = RawCapture(sourceApp = sourceAppLabel, capturedAt = now, body = body, extras = content.extras,
                identifiers = identifiers, result = CaptureResult.STATEMENT, reason = reason, fingerprint = fingerprint)
            val captured = when {
                card != null -> captures.recordStatement(log("Statement notice for ${card.name}. If you haven't saved this statement yet, review it in Bills."),
                    ph.notifly.domain.model.StatementDraft(cardAccountId = card.id, closingOn = notice.closingOn,
                        closingBalanceMinor = notice.closingBalanceMinor, minimumDueMinor = notice.minimumDueMinor,
                        dueOn = notice.dueOn, noticedOn = today, sourceApp = event.sourceApp))
                accounts.any { it.type == ph.notifly.domain.model.AccountType.CARD && !it.archived && event.sourceApp in it.linkedApps } ->
                    captures.record(log("Couldn't tell which of your cards this statement is for. Add it from the card on Home."))
                else -> null
            }
            if (captured != null) {
                if (captured != -1L) allowList.incrementCapturedCount(event.sourceApp)
                return
            }
        }
        billParser.parse(sourceAppLabel, body, today)?.let { found ->
            val due = found.dueOn.month.name.lowercase().replaceFirstChar { it.uppercase() } + " " + found.dueOn.day
            // The capture and its bill commit together, so a crash between them can't leave a receipt that hides the bill forever.
            val captured = captures.recordBill(RawCapture(sourceApp = sourceAppLabel, capturedAt = now, body = body, extras = content.extras, identifiers = identifiers,
                result = CaptureResult.BILL, reason = "Bill reminder: due $due. Review it in Bills.", fingerprint = fingerprint),
                ph.notifly.domain.model.Bill(name = found.name, amountMinor = found.amountMinor, startsOn = found.dueOn,
                    repeat = ph.notifly.domain.model.BillRepeat.ONCE, status = TransactionStatus.NEEDS_REVIEW, detected = true,
                    sourceApp = event.sourceApp, createdAt = now))
            if (captured != -1L) allowList.incrementCapturedCount(event.sourceApp)
            return
        }
        val otherFinanceApps = allowList.observeAll().first().filter { it.finance && it.packageName != event.sourceApp }.map { it.label }
        var parsed = false
        val id = when (val result = parser.parseNotification(sourceAppLabel, event.sourceApp, body, otherFinanceApps)) {
            is ParseOutcome.Unrecognized -> captures.record(RawCapture(sourceApp = sourceAppLabel, capturedAt = now, body = body, extras = content.extras, identifiers = identifiers,
                result = CaptureResult.UNRECOGNIZED, reason = result.reason, fingerprint = fingerprint))
            is ParseOutcome.Parsed -> {
                parsed = true
                val draft = result.draft
                val accounts = ledger.observeAccounts().first()
                val (from, to) = ph.notifly.domain.model.resolveTransactionAccounts(accounts, event.sourceApp, body, draft.type, draft.inbound)
                var account = if (draft.type == TransactionType.TRANSFER && draft.inbound == true) to else from
                var note = ""
                val primary = if (draft.type == TransactionType.TRANSFER) null
                    else ph.notifly.domain.model.primaryFallbackAccount(accounts, event.sourceApp, body)
                if (primary != null) {
                    val past = draft.merchant?.let { merchant ->
                        ph.notifly.domain.model.historyGuess(accounts.filter { event.sourceApp in it.linkedApps },
                            transactions.observeByStatus(TransactionStatus.CONFIRMED).first(), event.sourceApp, merchant)
                    }
                    account = past ?: primary
                    note = ph.notifly.domain.model.defaultAccountNote(account.name, fromHistory = past != null)
                }
                val reason = if (account == null) "Choose an account before creating this transaction. ${result.reason}" else note + result.reason
                val captured = captures.recordDraft(RawCapture(sourceApp = sourceAppLabel, capturedAt = now, body = body, extras = content.extras, identifiers = identifiers,
                    result = CaptureResult.NEEDS_REVIEW, matchedAmount = draft.matchedAmount,
                    matchedDirection = draft.matchedDirection, reason = reason, fingerprint = fingerprint),
                    ph.notifly.domain.model.CapturedDraft(title = draft.merchant ?: "Payment from $sourceAppLabel",
                        amountMinor = draft.amountMinor, type = draft.type, inbound = draft.inbound,
                        occurredAt = occurredAt, sourceApp = event.sourceApp, identifiers = identifiers,
                        accountId = if (draft.type == TransactionType.TRANSFER && from != null && to != null) from.id else account?.id,
                        toAccountId = to?.id.takeIf { draft.type == TransactionType.TRANSFER && from != null && to != null },
                        accountHint = ph.notifly.domain.model.printedLastFour(body)))
                if (captured != -1L) {
                    val metricReason = parseMetricReason(result.reason)
                    metrics.record(TransactionMetricEvent.PARSED, event.sourceApp, draft.type, metricReason)
                    metrics.record(TransactionMetricEvent.NEEDS_REVIEW, event.sourceApp, draft.type, metricReason)
                }
                captured
            }
        }
        if (id != -1L) {
            allowList.incrementCapturedCount(event.sourceApp)
            if (parsed) onParsed(id)
        }
    }
    fun connected(value: Boolean) { mutableConnection.value = if (value) "Connected" else "Disconnected" }
    fun storageError() { mutableConnection.value = "$CAPTURE_FAILED_PREFIX — check device storage, then reconnect" }
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
