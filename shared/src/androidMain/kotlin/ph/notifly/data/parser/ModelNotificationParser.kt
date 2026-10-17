package ph.notifly.data.parser

import android.content.Context
import java.io.FileNotFoundException
import ph.notifly.domain.model.TransactionType

const val MODEL_ASSET = "notification_model.json"

/** Bundled inference stays on the notification service's IO dispatcher. */
class ModelNotificationParser(
    context: Context,
    private val rules: NotificationParser,
    asset: String = MODEL_ASSET,
) {
    // The asset is fetched from a private release; builds without it fall back to rules only.
    private val classifier by lazy {
        try {
            context.assets.open(asset)
        } catch (_: FileNotFoundException) {
            null
        }?.bufferedReader()?.use { NotificationClassifier(it.readText()) }
    }

    fun parse(source: String, body: String, financeApps: Collection<String> = emptyList()): ParseOutcome {
        if (body.isBlank()) return ParseOutcome.Unrecognized("Empty notification body.")
        val input = if (source.isBlank()) body else "$source: $body"
        if (input.codePointCount(0, input.length) > 4096) {
            return ParseOutcome.Unrecognized("Notification exceeds the on-device model's input limit.")
        }
        // Ownership stays unknown: a direction prediction cannot establish a self-transfer.
        val model = classifier
        val prediction = model?.classify(source, body)
        val confident = model != null && prediction != null && prediction.confidence >= model.minConfidence
        val document = AmountContexts.select(body)?.let {
            !it.blocked && (it.nearest(AmountContexts.documents) != null || it.nearest(AmountContexts.bills) != null)
        } == true
        if (confident && prediction?.direction == "other" && !document) {
            return ParseOutcome.Unrecognized("On-device model identified a non-transaction notification.")
        }
        val hint = if (confident) when (prediction?.direction) {
            "income" -> TransactionType.INCOME
            "expense" -> TransactionType.EXPENSE
            else -> null
        } else null
        val parsed = rules.parse(body, financeApps, hint)
        return if ((!confident || prediction?.direction == "other") && parsed is ParseOutcome.Parsed) {
            parsed.copy(
                draft = parsed.draft.copy(directionConfidence = Confidence.LOW),
                reason = "Model confidence is low; rule-based suggestion needs review. ${parsed.reason}",
            )
        } else parsed
    }
}
