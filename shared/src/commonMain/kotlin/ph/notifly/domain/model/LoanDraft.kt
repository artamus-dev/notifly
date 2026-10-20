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

private fun exactSum(values: Collection<Long>): Long? {
    var total = 0L
    for (value in values) {
        if (value < 0 || total > Long.MAX_VALUE - value) return null
        total += value
    }
    return total
}
