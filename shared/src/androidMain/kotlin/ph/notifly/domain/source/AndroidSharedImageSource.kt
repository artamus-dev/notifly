package ph.notifly.domain.source

import android.content.Context
import android.net.Uri
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.data.share.DateSource
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.ReceiptDates
import ph.notifly.data.share.ShareSourceRules
import ph.notifly.data.share.SharedImageReader
import ph.notifly.data.share.SharedImageRejected
import ph.notifly.data.share.TextRecognizer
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
 * sharing is the user's explicit action. The image and its text are never logged or kept beyond the
 * capture row, which follows the same raw-text retention rules as notifications.
 */
class AndroidSharedImageSource(
    private val context: Context,
    private val reader: SharedImageReader,
    private val recognizer: TextRecognizer,
    private val captures: CaptureRepository,
    private val allowList: AllowListRepository,
    private val parser: ModelNotificationParser,
    private val ledger: LedgerRepository,
) : SharedImageSource {
    override suspend fun import(uri: String): SharedImageResult {
        ledger.initialize()
        captures.purgeExpired()
        val image = try {
            reader.read(Uri.parse(uri))
        } catch (e: SharedImageRejected) {
            return SharedImageResult.Rejected(e.message ?: "Couldn't import that image.")
        }
        val text = try {
            OcrRows.toText(recognizer.recognize(image.bitmap))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return SharedImageResult.Rejected("Couldn't read text from that image.")
        } finally {
            image.bitmap.recycle()
        }
        if (text.isBlank()) return SharedImageResult.Rejected("No text found in that image.")

        val zone = TimeZone.currentSystemDefault()
        val now = Clock.System.now()
        val imageTime = ShareSourceRules.fileNameTime(image.meta.displayName, zone)
            ?: image.meta.imageTimeMillis?.let { Instant.fromEpochMilliseconds(it) }
        val apps = allowList.observeAll().first()
        val sourcePackage = ShareSourceRules.decide(image.meta, text, apps.associate { it.label.lowercase() to it.packageName }, context.packageName)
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
        val id = when (val result = parser.parse(sourceLabel, text)) {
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
                        accountHint = ACCOUNT_HINT.find(text)?.groupValues?.get(1)?.takeLast(4)))
            }
        }
        return when {
            id == -1L -> SharedImageResult.Rejected("That image was already imported.")
            drafted -> SharedImageResult.Drafted
            else -> SharedImageResult.Unrecognized
        }
    }

    private fun fingerprint(text: String, sourcePackage: String?): String {
        val reference = REFERENCE.find(text)?.groupValues?.get(1)
        val basis = if (reference != null) "ref\u0000${sourcePackage.orEmpty()}\u0000$reference"
        else "text\u0000" + text.lowercase().replace(Regex("\\s+"), " ").trim()
        return MessageDigest.getInstance("SHA-256").digest(basis.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private companion object {
        val REFERENCE = Regex("(?i)\\bref(?:erence)?\\.?\\s*(?:no\\.?|number|#)?\\s*[:#]?\\s*([A-Z0-9]{6,})")
        val ACCOUNT_HINT = Regex("(?i)(?:ending(?: in)?|card|account)\\s*[:#*xX. -]*([0-9]{4,})")
    }
}
