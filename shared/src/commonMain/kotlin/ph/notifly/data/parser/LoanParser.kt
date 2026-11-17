package ph.notifly.data.parser

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.share.ReceiptDates
import ph.notifly.domain.model.LoanContradiction
import ph.notifly.domain.model.LoanDraft
import ph.notifly.domain.model.LoanField
import ph.notifly.domain.model.LoanDraftPayment

/** Shared-image loan statements are terms to review, never evidence of money moving. */
class LoanParser {
    private val amounts = NotificationParser()
    private val money = Regex("""(?i)^\s*(?:PHP|₱|P)?\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(\.[0-9]{2})?\s*$""")
    private val foreign = Regex("""(?i)\b(?:USD|EUR|GBP)\b|[$€£]""")
    private val installment = Regex("""^(\d{1,3})\s*/\s*(\d{1,3})\s*,?\s*((?:PHP|₱|P)?\s*[\d,.]+)(?:\s+(Paid|Unpaid))?$""", RegexOption.IGNORE_CASE)

    fun isLoan(text: String): Boolean {
        val heading = Regex("""(?i)\b(?:gloan|sloan|loan details|loan account|loan due|monthly repayment details)\b""")
        val terms = Regex("""(?i)\b(?:total loan amount|loan tenure|monthly repayment details|breakdown of charges|total amount due)\b""")
        return heading.containsMatchIn(text) && terms.containsMatchIn(text)
    }

    /** Null is still a loan when [isLoan] is true: callers must keep it out of transaction parsing. */
    fun parse(text: String, sourceLabel: String = ""): LoanDraft? {
        if (text.length > 4096 || !isLoan(text) || foreign.containsMatchIn(text)) return null
        val rows = text.lines().map(String::trim).filter(String::isNotBlank)
        val gloan = Regex("(?i)\\bgloan\\b").containsMatchIn(text) ||
            (sourceLabel.equals("GCash", true) && text.contains("Breakdown of Charges", true))
        val sloan = Regex("(?i)\\bsloan\\b").containsMatchIn(text) || sourceLabel.equals("Shopee", true)
        fun value(label: String): String? {
            val pattern = Regex("^${Regex.escape(label)}(?:\\s*:\\s*|\\s+|$)(.*)$", RegexOption.IGNORE_CASE)
            val matches = rows.mapIndexedNotNull { index, row ->
                val found = pattern.matchEntire(row) ?: return@mapIndexedNotNull null
                found.groupValues[1].ifBlank { rows.getOrNull(index + 1).orEmpty() }.trim()
            }.distinct()
            return matches.singleOrNull()
        }
        fun amount(label: String) = value(label)?.let(::minor)
        fun printedDate(label: String) = value(label)?.let(::parseDate)
        val counts = mutableSetOf<Int>()
        rows.forEach { row -> Regex("(?i)^Loan Tenure\\s+(\\d{1,3}) months?$").matchEntire(row)?.groupValues?.get(1)?.toIntOrNull()?.let(counts::add) }
        Regex("(?i)\\b\\d+ of (\\d{1,3}) paid\\b").find(text)?.groupValues?.get(1)?.toIntOrNull()?.let(counts::add)
        val payments = rows.mapIndexedNotNull { index, row ->
            val match = installment.matchEntire(row) ?: return@mapIndexedNotNull null
            val number = match.groupValues[1].toInt()
            val count = match.groupValues[2].toInt()
            if (number !in 1..count || count !in 1..600) return@mapIndexedNotNull null
            counts += count
            val amount = minor(match.groupValues[3])?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val tail = rows.drop(index + 1).takeWhile { !installment.matches(it) }.take(3)
            val statusRows = tail.takeWhile {
                it.equals("Paid", true) || it.equals("Unpaid", true) || it.startsWith("Due Date", true)
            }
            val status = (listOf(match.groupValues[4]) + statusRows.mapNotNull { row ->
                when {
                    row.equals("Paid", true) || row.equals("Unpaid", true) -> row
                    row.startsWith("Due Date", true) -> Regex("(?i)^Due Date:?\\s*(.+?)\\s+(Paid|Unpaid)$")
                        .matchEntire(row)?.takeIf { parseDate(it.groupValues[1]) != null }?.groupValues?.get(2)
                    else -> null
                }
            })
                .map(String::lowercase).filter { it == "paid" || it == "unpaid" }.distinct().singleOrNull()
            LoanDraftPayment(number, amount, tail.firstOrNull { it.startsWith("Due Date", true) }?.let(::parseDate),
                when (status) { "paid" -> true; "unpaid" -> false; else -> null })
        }
        // Conflicting or repeated installments need human review, rather than a guessed schedule.
        val uniquePayments = payments.takeIf { it.map { p -> p.number }.distinct().size == it.size }.orEmpty()
        val paidRow = value("Amount Paid")
        val paidParts = paidRow?.split(Regex("(?i)\\s+out of\\s+"))?.takeIf { it.size == 2 }
        val principalLabel = Regex("""(?i)^Total loan amount(?:\s*:\s*|\s+|$)(.*)$""")
        val totalLoan = rows.flatMapIndexed { index, row ->
            val match = principalLabel.matchEntire(row) ?: return@flatMapIndexed emptyList()
            val inline = match.groupValues[1].trim()
            if (inline.isNotEmpty()) listOfNotNull(minor(inline))
            else listOfNotNull(rows.getOrNull(index - 1)?.let(::minor), rows.getOrNull(index + 1)?.let(::minor))
        }.distinct().singleOrNull()
        val fees = listOf("Admin fee", "Total processing fee", "Penalties due", "Previous balance")
            .mapNotNull { label -> amount(label)?.let { label to it } }.toMap()
        val rates = listOf("Monthly interest rate", "Monthly processing fee %", "Interest rate")
            .mapNotNull { label -> value(label)?.takeIf { Regex("\\d+(?:\\.\\d+)?%").matches(it) }?.let { label to it } }.toMap()
        val lender = value("Lender") ?: rows.indexOfFirst { it.equals("Loan Account ID Lender", true) }
            .takeIf { it >= 0 }?.let { rows.getOrNull(it + 1)?.substringAfter(' ', "") }
        val breakdownRate = Regex("(?i)\\(Interest Rate:\\s*(\\d+(?:\\.\\d+)?%)\\)").find(text)?.groupValues?.get(1)
        val principal = totalLoan?.takeIf { it > 0 }
        val paymentCount = counts.singleOrNull()?.takeIf { it in 1..600 }
        val schedule = uniquePayments.sortedBy { it.number }
        val totalInterest = amount("Total Interest Amount")
        val paymentPrincipal = amount("Principal Amount")
        val interestDue = amount("Interest Due")
        val totalDue = amount("Total Amount Due")
        val paid = paidParts?.get(0)?.let(::minor)
        val totalPayable = paidParts?.get(1)?.let(::minor)
        // A printed total must equal its printed parts. A mismatch means one was misread (OCR can turn
        // ₱ into a leading 1) and which one is unknowable, so every amount involved stays missing.
        val scheduleTotal = LoanDraft("", paymentCount = paymentCount, payments = schedule).scheduleTotalMinor
        val feeTotal = LoanDraft("", fees = fees).feeMinor
        val base = if (principal != null && totalInterest != null) principal + totalInterest else null
        // Lenders differ on whether fees are added to the repayments or deducted at disbursement.
        val totalMismatch = base != null && scheduleTotal != null && scheduleTotal != base && scheduleTotal != feeTotal?.let { base + it }
        // Partial schedules have no total to compare, but no single installment can exceed the whole loan.
        val bound = base?.let { it + (feeTotal ?: 0) }
        val overRow = bound?.let { limit -> schedule.firstOrNull { it.amountMinor > limit } }
        val scheduleConflict = totalMismatch || overRow != null
        val charges = listOfNotNull(paymentPrincipal, interestDue, fees["Penalties due"], fees["Previous balance"])
        val chargeConflict = totalDue != null && charges.size == 4 && charges.sum() != totalDue
        val paidConflict = paid != null && totalPayable != null && paid > totalPayable
        // Only a passed equality check verifies; bound checks and absent inputs prove nothing.
        val scheduleVerified = base != null && scheduleTotal != null && !scheduleConflict
        val chargeVerified = totalDue != null && charges.size == 4 && charges.sum() == totalDue
        val monthlyFromDue = totalDue != null && totalDue > 0
        val verified = buildSet {
            if (scheduleVerified) {
                addAll(listOf(LoanField.PRINCIPAL, LoanField.INTEREST, LoanField.SCHEDULE, LoanField.PAYMENT_COUNT))
                if (!monthlyFromDue && schedule.isNotEmpty()) add(LoanField.MONTHLY_PAYMENT)
            }
            if (chargeVerified) {
                add(LoanField.PAYMENT_PRINCIPAL)
                if (monthlyFromDue) add(LoanField.MONTHLY_PAYMENT)
                if (totalInterest == null) add(LoanField.INTEREST)
            }
        }
        val verifiedFees = buildSet {
            if (scheduleVerified && scheduleTotal != base && feeTotal != null && scheduleTotal == base!! + feeTotal)
                addAll(fees.keys.intersect(setOf("Admin fee", "Total processing fee")))
            if (chargeVerified) addAll(setOf("Penalties due", "Previous balance"))
        }
        val contradictions = listOfNotNull(
            if (totalMismatch) LoanContradiction(LoanContradiction.Kind.SCHEDULE_TOTAL, scheduleTotal!!, base!!, feeTotal?.let { base + it })
            else overRow?.let { LoanContradiction(LoanContradiction.Kind.PAYMENT_ABOVE_LOAN, it.amountMinor, bound!!, payment = it.number) },
            if (chargeConflict) LoanContradiction(LoanContradiction.Kind.CHARGES, charges.sum(), totalDue!!) else null,
            if (paidConflict) LoanContradiction(LoanContradiction.Kind.PAID_ABOVE_TOTAL, paid!!, totalPayable!!) else null,
        )
        val conflictingFees = (if (scheduleConflict) setOf("Admin fee", "Total processing fee") else emptySet()) +
            (if (chargeConflict) setOf("Penalties due", "Previous balance") else emptySet())
        return LoanDraft(
            name = when { gloan -> "GLoan"; sloan -> "SLoan"; else -> "Loan" },
            lender = lender?.takeIf { it.length <= 100 && it.any(Char::isLetter) }.orEmpty(),
            principalMinor = principal.takeUnless { scheduleConflict },
            // GLoan's charge breakdown shows this installment's principal, not the original borrowing.
            paymentPrincipalMinor = paymentPrincipal.takeUnless { chargeConflict },
            totalPayableMinor = totalPayable.takeUnless { paidConflict },
            paidMinor = paid.takeUnless { paidConflict },
            monthlyPaymentMinor = if (totalDue != null && totalDue > 0) totalDue.takeUnless { chargeConflict }
                else schedule.firstOrNull()?.amountMinor.takeUnless { scheduleConflict },
            paymentCount = paymentCount,
            startedOn = printedDate("Start Date"),
            nextDueOn = printedDate("Loan Due on"),
            interestMinor = if (totalInterest != null) totalInterest.takeUnless { scheduleConflict }
                else interestDue.takeUnless { chargeConflict },
            fees = fees - conflictingFees, rates = rates + listOfNotNull(breakdownRate?.let { "Interest due rate" to it }).toMap(),
            payments = if (scheduleConflict) emptyList() else schedule,
            verified = verified, verifiedFees = verifiedFees, contradictions = contradictions,
        )
    }

    private fun minor(value: String): Long? {
        val match = money.matchEntire(value) ?: return null
        // A bare integer can be a loan ID or a count; require currency or printed centavos.
        if (match.groupValues[2].isEmpty() && !Regex("(?i)^(?:PHP|₱|P)").containsMatchIn(value.trim())) return null
        return runCatching { amounts.toMinorUnits(match.groupValues[1] + match.groupValues[2]) }.getOrNull()
    }

    private fun parseDate(value: String): LocalDate? = ReceiptDates.fromText(value, null, TimeZone.UTC)?.toLocalDateTime(TimeZone.UTC)?.date
}
