package ph.notifly.ui

import androidx.savedstate.SavedState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import ph.notifly.domain.model.LoanDraft

/** Uses the existing saved editor draft, so rotation/process restoration never records a debt. */
fun LoanDraft.toDebtReviewDraft(paidPaymentDrafts: Int = 0): SavedState {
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
        paymentPrincipalMinor?.let { add("Principal in this payment: ${amountText(it)} PHP (not the original loan amount)") }
        interestMinor?.let { add("Interest shown: ${amountText(it)} PHP") }
        fees.forEach { (label, amount) -> add("$label: ${amountText(amount)} PHP") }
        rates.forEach { (label, rate) -> add("$label: $rate") }
        payments.forEach { payment ->
            add("Payment ${payment.number}: ${amountText(payment.amountMinor)} PHP · ${payment.dueOn ?: "date unread"} · " +
                when (payment.paid) { true -> "Paid"; false -> "Unpaid"; null -> "status unread" })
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
        reviewingLoan = true, paidPaymentDrafts = paidPaymentDrafts, note = note).toSavedDraft()
}
