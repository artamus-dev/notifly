package ph.notifly.ui

import androidx.savedstate.SavedState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import ph.notifly.domain.model.LoanContradiction
import ph.notifly.domain.model.LoanDraft
import ph.notifly.domain.model.LoanField

/** Uses the existing saved editor draft, so rotation/process restoration never records a debt. */
fun LoanDraft.toDebtReviewDraft(paidPaymentDrafts: Int = 0, imageHandle: String = ""): SavedState {
    val first = payments.singleOrNull { it.number == 1 }?.dueOn
    val monthly = first != null && payments.all { payment ->
        payment.dueOn == first.plus(payment.number - 1, DateTimeUnit.MONTH)
    }
    val scheduleTotal = scheduleTotalMinor
    val exactTotal = totalPayableMinor ?: scheduleTotal
    val regularAmounts = payments.isNotEmpty() && payments.dropLast(1).all { it.amountMinor == monthlyPaymentMinor }
    val note = buildList {
        add("Read from a shared loan image. Verify the terms before saving.")
        if (paidPaymentDrafts > 0) add("Paid-payment drafts await review in Assign accounts. If Already paid includes a payment, keep it unlinked or subtract its amount before linking. If it is not included, link the confirmed payment to the debt or add its amount to Already paid, once only.")
        startedOn?.let { add("Start date: $it") }
        nextDueOn?.let { add("Current due date: $it") }
        paymentPrincipalMinor?.let { add("Principal in this payment: ${amountText(it)} PHP (not the original loan amount)" + unchecked(LoanField.PAYMENT_PRINCIPAL !in verified)) }
        interestMinor?.let { add("Interest shown: ${amountText(it)} PHP" + unchecked(LoanField.INTEREST !in verified)) }
        fees.forEach { (label, amount) -> add("$label: ${amountText(amount)} PHP" + unchecked(label !in verifiedFees)) }
        rates.forEach { (label, rate) -> add("$label: $rate") }
        payments.forEach { payment ->
            add("Payment ${payment.number}: ${amountText(payment.amountMinor)} PHP · ${payment.dueOn ?: "date unread"} · " +
                when (payment.paid) { true -> "Paid"; false -> "Unpaid"; null -> "status unread" } + unchecked(LoanField.SCHEDULE !in verified))
        }
        if (totalPayableMinor == null && scheduleTotal != null) add("Total to repay is the sum of the complete printed schedule.")
        if (principalMinor == null) add("Original amount borrowed is not shown. Enter it from your loan documents.")
        if (!monthly) add("First installment date needs review. Current due dates do not establish the start of the schedule.")
        if (payments.isNotEmpty() && !regularAmounts) add("Payments vary within the schedule. Reconcile the installment amount and dates before saving.")
        if (payments.isNotEmpty() && !completeSchedule) add("Only part of the repayment schedule was read. Verify the payment count and total.")
    }.joinToString("\n")
    return DebtEditorState(name = name, counterparty = lender,
        principal = principalMinor?.let(::amountText).orEmpty(),
        total = exactTotal?.let(::amountText).orEmpty(),
        installment = monthlyPaymentMinor?.let(::amountText).orEmpty(), count = paymentCount?.toString().orEmpty(),
        paidBefore = previouslyPaidMinor?.let(::amountText).orEmpty(), fee = feeMinor?.let(::amountText).orEmpty(),
        firstDue = first.takeIf { monthly } ?: DebtEditorState().firstDue, firstDueConfirmed = monthly && regularAmounts,
        reviewingLoan = true, paidPaymentDrafts = paidPaymentDrafts, imageHandle = imageHandle, note = note,
        unverified = unverifiedFields(exactTotal), contradictions = contradictions.map(::contradictionText)).toSavedDraft()
}

private fun unchecked(unverified: Boolean) = if (unverified) " (not checked against a printed total)" else ""

private fun LoanDraft.unverifiedFields(exactTotal: Long?): Set<DebtField> = buildSet {
    if (principalMinor != null && LoanField.PRINCIPAL !in verified) add(DebtField.PRINCIPAL)
    if (exactTotal != null && (if (totalPayableMinor != null) LoanField.TOTAL_PAYABLE else LoanField.SCHEDULE) !in verified) add(DebtField.TOTAL)
    if (monthlyPaymentMinor != null && LoanField.MONTHLY_PAYMENT !in verified) add(DebtField.INSTALLMENT)
    if (paymentCount != null && LoanField.PAYMENT_COUNT !in verified) add(DebtField.COUNT)
    if (previouslyPaidMinor != null && (if (paidMinor != null) LoanField.PAID else LoanField.SCHEDULE) !in verified) add(DebtField.PAID_BEFORE)
    if (feeMinor != null && !verifiedFees.containsAll(fees.keys intersect setOf("Admin fee", "Total processing fee"))) add(DebtField.FEE)
}

private fun contradictionText(c: LoanContradiction): String {
    val read = money(c.readMinor)
    val expected = money(c.expectedMinor)
    return when (c.kind) {
        LoanContradiction.Kind.SCHEDULE_TOTAL -> "The payments add up to $read, but the amount borrowed plus interest is $expected" +
            (c.withFeesMinor?.let { " (${money(it)} with fees)" } ?: "") +
            ". One of these was misread, so the amount borrowed, interest, fees and payments are blank. Enter them from the image."
        LoanContradiction.Kind.PAYMENT_ABOVE_LOAN -> "Payment ${c.payment} reads $read, more than the whole loan of $expected. " +
            "One of these was misread, so the amount borrowed, interest, fees and payments are blank. Enter them from the image."
        LoanContradiction.Kind.CHARGES -> "This payment's charges add up to $read, but Total Amount Due reads $expected. " +
            "One of these was misread, so the charges and the payment amount are blank. Enter them from the image."
        LoanContradiction.Kind.PAID_ABOVE_TOTAL -> "Amount Paid reads $read, more than its total of $expected. " +
            "One of these was misread, so both are blank. Enter them from the image."
    }
}
