package ph.notifly.domain.source

import android.content.Context
import android.net.Uri
import java.security.MessageDigest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.data.parser.ReceiptParser
import ph.notifly.data.share.DateSource
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.ReviewImageStore
import ph.notifly.data.share.ReceiptDates
import ph.notifly.data.share.ShareSourceRules
import ph.notifly.data.share.SharedImageReader
import ph.notifly.data.share.SharedImageRejected
import ph.notifly.data.share.TextRecognizer
import ph.notifly.data.share.recordLoanPayments
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.resolveTransactionAccounts
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.domain.repository.LedgerRepository

/**
 * Mirrors [NotificationTransactionSource.capture] for one shared image. Not gated by the allow-list:
 * sharing is the user's explicit action. The image and its text are never logged or written to storage;
 * the text is kept only in the capture row, which follows the same raw-text retention rules as
 * notifications. A loan image stays in memory for its review ([ReviewImageStore]).
 */
class AndroidSharedImageSource(
    private val context: Context,
    private val reader: SharedImageReader,
    private val recognizer: TextRecognizer,
    private val captures: CaptureRepository,
    private val allowList: AllowListRepository,
    private val parser: ModelNotificationParser,
    private val ledger: LedgerRepository,
    private val receipts: ReceiptParser = ReceiptParser(),
) : SharedImageSource {
    override suspend fun import(uri: String, referrerPackage: String?): SharedImageResult {
        ledger.initialize()
        captures.purgeExpired()
        val image = try {
            reader.read(Uri.parse(uri))
        } catch (e: SharedImageRejected) {
            return SharedImageResult.Rejected(e.message ?: "Couldn't import that image.")
        }
        var kept = false
        try {
            val text = try {
                // Not cancellable: the bitmap is recycled after this returns and the OCR engine may still be reading it.
                OcrRows.toText(withContext(NonCancellable) { recognizer.recognize(image.bitmap) })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return SharedImageResult.Rejected("Couldn't read text from that image.")
            }
            if (text.isBlank()) return SharedImageResult.Rejected("No text found in that image.")

            val zone = TimeZone.currentSystemDefault()
            val now = Clock.System.now()
            val imageTime = ShareSourceRules.fileNameTime(image.meta.displayName, zone)
                ?: image.meta.imageTimeMillis?.let { Instant.fromEpochMilliseconds(it) }
            val loans = ph.notifly.data.parser.LoanParser()
            if (loans.isLoan(text)) {
                val hint = image.meta.displayName.orEmpty().substringBeforeLast('.').substringAfterLast('_')
                val draft = loans.parse(text, hint)
                    ?: return SharedImageResult.Rejected("Couldn't read loan terms from that image. Enter them manually.")
                val paidDrafts = captures.recordLoanPayments(draft, now, imageTime ?: now, zone,
                    fingerprint(text, null), text)
                val handle = ReviewImageStore.put(image.bitmap)
                kept = true
                return SharedImageResult.Loan(draft, paidDrafts, handle)
            }

            val apps = allowList.observeAll().first()
            val sourcePackage = ShareSourceRules.decide(image.meta.copy(referrerPackage = referrerPackage), text, apps.associate { it.label.lowercase() to it.packageName }, context.packageName)
            val sourceLabel = apps.firstOrNull { it.packageName == sourcePackage }?.label.orEmpty()
            val logLabel = sourceLabel.ifBlank { "Shared image" }
            val receiptAt = ReceiptDates.fromText(text, imageTime, zone)
            val (occurredAt, dateSource) = when {
                receiptAt != null -> receiptAt to DateSource.RECEIPT
                imageTime != null -> imageTime to DateSource.IMAGE_TIME
                else -> now to DateSource.SHARE_TIME
            }
            val dateNote = when (dateSource) {
                DateSource.RECEIPT -> ""
                DateSource.IMAGE_TIME -> " No date on the image; using when the image was saved."
                DateSource.SHARE_TIME -> " No date on the image; using when it was shared."
            }
            val fingerprint = fingerprint(text, sourcePackage)

            var drafted = false
            val financeApps = apps.filter { it.finance && it.packageName != sourcePackage }.map { it.label }
            val result = parseShared(receipts, parser, sourceLabel, text, financeApps)
            captures.releaseUnusedReceipt(fingerprint, (result as? ParseOutcome.Parsed)?.draft?.amountMinor, sourcePackage.orEmpty())
            val id = when (result) {
                is ParseOutcome.Unrecognized -> captures.record(RawCapture(sourceApp = logLabel, capturedAt = now, body = text,
                    result = CaptureResult.UNRECOGNIZED, reason = "From a shared image. ${result.reason}", fingerprint = fingerprint))
                is ParseOutcome.Parsed -> {
                    drafted = true
                    val draft = result.draft
                    val (from, to) = resolveTransactionAccounts(ledger.observeAccounts().first(), sourcePackage.orEmpty(), text, draft.type, draft.inbound)
                    val account = if (draft.type == TransactionType.TRANSFER && draft.inbound == true) to else from
                    val reason = (if (account == null) "Choose an account before creating this transaction. ${result.reason}" else result.reason)
                    captures.recordDraft(RawCapture(sourceApp = logLabel, capturedAt = now, body = text, result = CaptureResult.NEEDS_REVIEW,
                        matchedAmount = draft.matchedAmount, matchedDirection = draft.matchedDirection,
                        reason = "From a shared image. $reason$dateNote", fingerprint = fingerprint),
                        CapturedDraft(title = draft.merchant ?: "Payment from $logLabel", amountMinor = draft.amountMinor,
                            type = draft.type, inbound = draft.inbound, occurredAt = occurredAt, sourceApp = sourcePackage.orEmpty(),
                            accountId = if (draft.type == TransactionType.TRANSFER && from != null && to != null) from.id else account?.id,
                            toAccountId = to?.id.takeIf { draft.type == TransactionType.TRANSFER && from != null && to != null },
                            accountHint = ph.notifly.domain.model.printedLastFour(text), feeMinor = draft.feeMinor))
                }
            }
            return when {
                id == -1L -> SharedImageResult.Rejected("That image was already imported.")
                drafted -> SharedImageResult.Drafted(ledger.observeDrafts().first().any { it.captureId == id })
                else -> SharedImageResult.Unrecognized
            }
        } finally {
            if (!kept) image.bitmap.recycle()
        }
    }

    private fun fingerprint(text: String, sourcePackage: String?): String {
        val reference = REFERENCE.find(text)?.groupValues?.get(1)
        val basis = if (reference != null) "ref\u0000${sourcePackage.orEmpty()}\u0000$reference"
        else "text\u0000" + text.lowercase().replace(Regex("\\s+"), " ").trim()
        return MessageDigest.getInstance("SHA-256").digest(basis.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    internal companion object {
        // A digit is required, so wording such as "Reference number will follow" is never a reference.
        val REFERENCE = Regex("(?i)\\bref(?:erence)?\\.?\\s*(?:no\\.?|number|#)?\\s*[:#]?\\s*((?=[A-Z0-9]*[0-9])[A-Z0-9]{6,})")
    }
}

/**
 * Receipt rows first, then the notification parser. The size limit applies to both, and a receipt
 * that is failed or pending stays Unrecognized rather than falling through.
 */
internal fun parseShared(receipts: ReceiptParser, parser: ModelNotificationParser, label: String, text: String,
                         financeApps: Collection<String>): ParseOutcome {
    val input = if (label.isBlank()) text else "$label: $text"
    if (input.codePointCount(0, input.length) > 4096) return ParseOutcome.Unrecognized("Text exceeds the on-device parser's input limit.")
    if (ph.notifly.data.parser.LoanParser().isLoan(text)) return ParseOutcome.Unrecognized("Loan terms need debt review, not a transaction.")
    return receipts.parse(text, financeApps) ?: parser.parse(label, text, financeApps)
}
