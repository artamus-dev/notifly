package ph.notifly.domain.model

import kotlinx.datetime.LocalDate

/** Values read from a shared image. Missing terms stay missing until the user reviews them. */
data class LoanDraft(
    val name: String,
    val lender: String = "",
    val principalMinor: Long? = null,
    val paymentPrincipalMinor: Long? = null,
    val totalPayableMinor: Long? = null,
    val paidMinor: Long? = null,
    val monthlyPaymentMinor: Long? = null,
    val paymentCount: Int? = null,
    val startedOn: LocalDate? = null,
    val nextDueOn: LocalDate? = null,
    val interestMinor: Long? = null,
    val fees: Map<String, Long> = emptyMap(),
    val rates: Map<String, String> = emptyMap(),
    val payments: List<LoanDraftPayment> = emptyList(),
    /** Read amounts a printed total confirmed by equality; every other read amount is unverified. Bounds never verify. */
    val verified: Set<LoanField> = emptySet(),
    /** Keys of [fees] a printed total confirmed by equality. */
    val verifiedFees: Set<String> = emptySet(),
    /** Printed totals that disagreed with their printed parts; the amounts involved stay null. */
    val contradictions: List<LoanContradiction> = emptyList(),
) {
    /** Sum only a complete, uniquely numbered schedule; never extrapolate a missing payment. */
    val completeSchedule: Boolean get() = paymentCount != null && payments.size == paymentCount &&
        payments.map { it.number }.sorted() == (1..paymentCount).toList()
    val scheduleTotalMinor: Long? get() = if (completeSchedule) exactSum(payments.map { it.amountMinor }) else null
    val previouslyPaidMinor: Long? get() = paidMinor ?: if (completeSchedule && payments.all { it.paid != null })
        exactSum(payments.filter { it.paid == true }.map { it.amountMinor }) else null
    val feeMinor: Long? get() = fees.filterKeys { it == "Admin fee" || it == "Total processing fee" }
        .values.takeIf { it.isNotEmpty() }?.let(::exactSum)
}

data class LoanDraftPayment(val number: Int, val amountMinor: Long, val dueOn: LocalDate?, val paid: Boolean?)

/** [SCHEDULE] covers every row in [LoanDraft.payments]; [PAYMENT_COUNT] needs those rows to be the complete schedule. */
enum class LoanField { PRINCIPAL, TOTAL_PAYABLE, PAID, MONTHLY_PAYMENT, PAYMENT_COUNT, INTEREST, PAYMENT_PRINCIPAL, SCHEDULE }

/**
 * Values as read, shown so the person can find the misread one; never used to fill a field.
 * [SCHEDULE_TOTAL]: [readMinor] is the complete schedule's sum, [expectedMinor] principal + total interest and
 * [withFeesMinor] that plus admin/processing fees when printed. [PAYMENT_ABOVE_LOAN]: [readMinor] is payment
 * [payment], [expectedMinor] principal + interest + fees. [CHARGES]: the charge breakdown's sum against Total Amount
 * Due. [PAID_ABOVE_TOTAL]: Amount Paid against its "out of" total.
 */
data class LoanContradiction(val kind: Kind, val readMinor: Long, val expectedMinor: Long,
                             val withFeesMinor: Long? = null, val payment: Int? = null) {
    enum class Kind { SCHEDULE_TOTAL, PAYMENT_ABOVE_LOAN, CHARGES, PAID_ABOVE_TOTAL }
}

private fun exactSum(values: Collection<Long>): Long? {
    var total = 0L
    for (value in values) {
        if (value < 0 || total > Long.MAX_VALUE - value) return null
        total += value
    }
    return total
}
