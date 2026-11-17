package ph.notifly.data.share

import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.LoanDraft
import ph.notifly.domain.model.LoanField
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.CaptureRepository
import kotlin.time.Instant

internal data class LoanPaymentDraft(val key: String, val draft: CapturedDraft, val reason: String)

/** Explicit paid rows take precedence over a paid total, so the same money is never drafted twice. */
internal fun LoanDraft.paidPaymentDrafts(fallbackAt: Instant, zone: TimeZone): List<LoanPaymentDraft> {
    val paid = payments.filter { it.paid == true && it.amountMinor > 0 }
    val caveat = "Choose the paying account and check the date before confirming. Discard this draft if already recorded. " +
        "If Already paid includes this payment, keep it unlinked or subtract its amount before linking. " +
        "If it is not included, link the confirmed payment to the debt or add its amount to Already paid, once only."
    if (paid.isNotEmpty()) return paid.map { payment ->
        val dateNote = payment.dueOn?.let { "The suggested date is the printed due date ($it), not a verified payment date." }
            ?: "Payment date is missing; image/share time is a placeholder."
        LoanPaymentDraft("installment-${payment.number}",
            CapturedDraft(title = "$name paid installment ${payment.number} (check date)", amountMinor = payment.amountMinor,
                type = TransactionType.EXPENSE, inbound = null,
                occurredAt = payment.dueOn?.atTime(12, 0)?.toInstant(zone) ?: fallbackAt, sourceApp = ""),
            "From a shared loan image. Installment marked Paid. " +
                (if (LoanField.SCHEDULE !in verified) "The amount is not checked against a printed total. " else "") + "$dateNote $caveat")
    }
    val total = paidMinor?.takeIf { it > 0 } ?: return emptyList()
    return listOf(LoanPaymentDraft("paid-summary",
        CapturedDraft(title = "$name amount paid (summary; check dates)", amountMinor = total,
            type = TransactionType.EXPENSE, inbound = null, occurredAt = fallbackAt, sourceApp = ""),
        "From a shared loan image. Aggregate amount paid, not an individual payment. " +
            (if (LoanField.PAID !in verified) "The amount is not checked against a printed total. " else "") + "Individual amounts and dates are missing; image/share time is a placeholder. $caveat"))
}

/** Uses the existing atomic capture/draft write and its persistent per-image replay reservation. */
internal suspend fun CaptureRepository.recordLoanPayments(loan: LoanDraft, capturedAt: Instant, fallbackAt: Instant,
    zone: TimeZone, imageFingerprint: String, text: String): Int {
    var created = 0
    for (payment in loan.paidPaymentDrafts(fallbackAt, zone)) {
        val id = recordDraft(RawCapture(sourceApp = loan.name, capturedAt = capturedAt, body = text,
            result = CaptureResult.NEEDS_REVIEW, matchedDirection = "Paid", reason = payment.reason,
            fingerprint = "loan-paid:$imageFingerprint:${payment.key}"), payment.draft)
        if (id != -1L) created++
    }
    return created
}
