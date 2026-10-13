package ph.notifly.ios

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.datetime.TimeZone
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import ph.notifly.data.local.sharedStorageAvailable
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.data.parser.ReceiptParser
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.ReceiptDates
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.source.OcrLine

/**
 * iOS capture entry points: text from a Shortcuts automation (bank SMS, email) and OCR lines from
 * one shared image. Parsed on the device and stored like Android captures: drafts await review and
 * pick an account there. Neither the text nor the image is logged, and the image is never stored.
 */
object IosCapture : KoinComponent {
    private val captures: CaptureRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val parser: NotificationParser by inject()
    private val receipts by lazy { ReceiptParser(parser) }

    /** False when the App Group is not provisioned: the share extension would write to its own sandbox. */
    fun sharingAvailable(): Boolean = sharedStorageAvailable()

    /** Returns true when a new draft awaits review. */
    @Throws(Throwable::class)
    suspend fun capture(source: String, text: String): Boolean {
        val body = text.trim()
        if (body.isEmpty()) return false
        val label = source.trim().ifEmpty { "Shortcuts" }
        return record(parser.parse(body), label, body, Clock.System.now(), reasonPrefix = "", fingerprint = null) == Recorded.DRAFTED
    }

    /** Vision lines in any consistent integer scale. Returns the message shown in the share sheet. */
    @Throws(Throwable::class)
    suspend fun captureImage(lines: List<OcrLine>): String {
        val text = OcrRows.toText(lines)
        if (text.isBlank()) return "No text found in that image."
        val receiptAt = ReceiptDates.fromText(text, null, TimeZone.currentSystemDefault())
        val dateNote = if (receiptAt == null) " No date on the image; using when it was shared." else ""
        val outcome = receipts.parse(text) ?: parser.parse(text)
        return when (record(outcome, "Shared image", text, receiptAt ?: Clock.System.now(), "From a shared image. ", fingerprint(text), dateNote)) {
            Recorded.DRAFTED -> "Added to Needs review."
            Recorded.UNRECOGNIZED -> "No transaction found in that image."
            Recorded.DUPLICATE -> "That image was already imported."
        }
    }

    private enum class Recorded { DRAFTED, UNRECOGNIZED, DUPLICATE }

    private suspend fun record(
        outcome: ParseOutcome, label: String, body: String, occurredAt: Instant,
        reasonPrefix: String, fingerprint: String?, dateNote: String = "",
    ): Recorded {
        ledger.initialize()
        captures.purgeExpired()
        val now = Clock.System.now()
        val id = when (outcome) {
            is ParseOutcome.Unrecognized -> captures.record(RawCapture(sourceApp = label, capturedAt = now, body = body,
                result = CaptureResult.UNRECOGNIZED, reason = reasonPrefix + outcome.reason, fingerprint = fingerprint))
            is ParseOutcome.Parsed -> {
                val draft = outcome.draft
                val id = captures.recordDraft(
                    RawCapture(sourceApp = label, capturedAt = now, body = body, result = CaptureResult.NEEDS_REVIEW,
                        matchedAmount = draft.matchedAmount, matchedDirection = draft.matchedDirection, fingerprint = fingerprint,
                        reason = "${reasonPrefix}Choose an account before creating this transaction. ${outcome.reason}$dateNote"),
                    CapturedDraft(title = draft.merchant ?: "Payment from $label", amountMinor = draft.amountMinor,
                        type = draft.type, inbound = draft.inbound, occurredAt = occurredAt, sourceApp = label,
                        feeMinor = draft.feeMinor),
                )
                if (id != -1L) return Recorded.DRAFTED
                id
            }
        }
        return if (id == -1L) Recorded.DUPLICATE else Recorded.UNRECOGNIZED
    }

    /** Same image shared twice is deduplicated on its normalised text, hashed so the text is not kept past retention. */
    @OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
    private fun fingerprint(text: String): String {
        val input = ("text\u0000" + text.lowercase().replace(Regex("\\s+"), " ").trim()).encodeToByteArray().asUByteArray()
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        input.usePinned { i ->
            digest.usePinned { d -> CC_SHA256(if (input.isEmpty()) null else i.addressOf(0), input.size.convert(), d.addressOf(0)) }
        }
        return digest.joinToString("") { it.toString(16).padStart(2, '0') }
    }
}
