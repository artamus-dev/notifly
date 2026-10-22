package ph.notifly.domain.diagnostics

import ph.notifly.domain.model.TransactionType

enum class TransactionMetricEvent(val metricName: String) {
    PARSED("notification.parsed"),
    NEEDS_REVIEW("transaction.needs_review"),
    KEPT("notification.kept"),
    CONFIRMED("transaction.confirmed"),
    DISCARDED("notification.discarded"),
    MANUAL_CONVERSION("transaction.manual_conversion"),
}

/** Fixed categories only: parser reason text can contain merchant or other notification data. */
enum class TransactionMetricReason {
    CLEAN_MATCH, LIKELY_TRANSFER, SELF_TRANSFER, PREAUTH_HOLD, AMBIGUOUS_DIRECTION,
    RECEIPT_OR_INVOICE, DISTANT_EVIDENCE, MODEL_SUGGESTION, MISSING_MERCHANT, OTHER,
    USER_CONFIRMED, USER_DISCARDED, CAPTURE_TO_MANUAL,
}

interface TransactionMetrics {
    fun record(event: TransactionMetricEvent, sourceApp: String?, direction: TransactionType?, reason: TransactionMetricReason)

    object None : TransactionMetrics {
        override fun record(event: TransactionMetricEvent, sourceApp: String?, direction: TransactionType?, reason: TransactionMetricReason) = Unit
    }
}

/** Convert parser prose to a fixed bucket; never send the prose itself. */
fun parseMetricReason(reason: String): TransactionMetricReason = when {
    reason.startsWith("Mentions ") -> TransactionMetricReason.LIKELY_TRANSFER
    reason.startsWith("Destination looks") -> TransactionMetricReason.SELF_TRANSFER
    reason.startsWith("Pre-authorisation hold") -> TransactionMetricReason.PREAUTH_HOLD
    reason.startsWith("Both inbound and outbound") -> TransactionMetricReason.AMBIGUOUS_DIRECTION
    reason.startsWith("Receipt or invoice") -> TransactionMetricReason.RECEIPT_OR_INVOICE
    reason.startsWith("Transaction wording is farther") -> TransactionMetricReason.DISTANT_EVIDENCE
    reason.startsWith("Direction suggested by the on-device model") || reason.startsWith("Model confidence is low") -> TransactionMetricReason.MODEL_SUGGESTION
    reason.startsWith("Amount and direction matched, but no merchant") -> TransactionMetricReason.MISSING_MERCHANT
    reason.startsWith("Amount and direction matched cleanly") -> TransactionMetricReason.CLEAN_MATCH
    else -> TransactionMetricReason.OTHER
}
