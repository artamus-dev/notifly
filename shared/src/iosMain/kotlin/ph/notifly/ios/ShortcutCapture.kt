package ph.notifly.ios

import kotlin.time.Clock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.domain.repository.LedgerRepository

/**
 * Text handed over by a Shortcuts automation (bank SMS, email). Parsed on the device and stored
 * like a notification capture: drafts await review and pick an account there. The text is never logged.
 */
object ShortcutCapture : KoinComponent {
    private val captures: CaptureRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val parser: NotificationParser by inject()

    /** Returns true when a new draft awaits review. */
    @Throws(Throwable::class)
    suspend fun capture(source: String, text: String): Boolean {
        val body = text.trim()
        if (body.isEmpty()) return false
        ledger.initialize()
        captures.purgeExpired()
        val sourceApp = source.trim().ifEmpty { "Shortcuts" }
        val now = Clock.System.now()
        return when (val result = parser.parse(body)) {
            is ParseOutcome.Unrecognized -> {
                captures.record(RawCapture(sourceApp = sourceApp, capturedAt = now, body = body,
                    result = CaptureResult.UNRECOGNIZED, reason = result.reason))
                false
            }
            is ParseOutcome.Parsed -> {
                val draft = result.draft
                captures.recordDraft(
                    RawCapture(sourceApp = sourceApp, capturedAt = now, body = body, result = CaptureResult.NEEDS_REVIEW,
                        matchedAmount = draft.matchedAmount, matchedDirection = draft.matchedDirection,
                        reason = "Choose an account before creating this transaction. ${result.reason}"),
                    CapturedDraft(title = draft.merchant ?: "Payment from $sourceApp", amountMinor = draft.amountMinor,
                        type = draft.type, inbound = draft.inbound, occurredAt = now, sourceApp = sourceApp,
                        feeMinor = draft.feeMinor),
                ) != -1L
            }
        }
    }
}
