package ph.notifly.data.share

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.data.parser.LoanParser
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class LoanPaymentsTest {
    private val fallback = Instant.parse("2030-10-20T08:00:00Z")

    @Test fun onlyExplicitPaidRowsBecomeExpenseDraftsAndAPaidTotalIsNotAddedAgain() {
        val loan = LoanDraft("[TEST] SLoan", paidMinor = 82_800, paymentCount = 3, fees = mapOf("Admin fee" to 1_200), payments = listOf(
            LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
            LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
            LoanDraftPayment(3, 41_399, LocalDate(2030, 11, 24), null)))
        val payment = loan.paidPaymentDrafts(fallback, TimeZone.UTC).single()
        assertEquals("installment-1", payment.key)
        assertEquals(41_400L, payment.draft.amountMinor)
        assertEquals(TransactionType.EXPENSE, payment.draft.type)
        assertEquals(0L, payment.draft.feeMinor, "The paid amount already includes its loan charges")
        assertNull(payment.draft.accountId)
        assertNull(payment.draft.accountHint)
        assertNull(payment.draft.inbound, "A historical loan payment must never auto-pair as a confirmed transfer")
        assertEquals(Instant.parse("2030-09-24T12:00:00Z"), payment.draft.occurredAt)
        assertTrue(payment.reason.contains("not a verified payment date"))
        assertTrue(payment.reason.contains("unlinked"))
    }

    @Test fun paidSummaryStaysOneClearlyLabeledDraftWithAnUnverifiedDate() {
        val loan = LoanDraft("[TEST] GLoan", paidMinor = 13_110, monthlyPaymentMinor = 6_555, paymentCount = 18)
        val payment = loan.paidPaymentDrafts(fallback, TimeZone.UTC).single()
        assertEquals("paid-summary", payment.key)
        assertEquals(13_110L, payment.draft.amountMinor)
        assertEquals(fallback, payment.draft.occurredAt)
        assertTrue(payment.draft.title.contains("summary; check dates"))
        assertTrue(payment.reason.contains("not an individual payment"))
        assertTrue(payment.reason.contains("placeholder"))
    }

    @Test fun missingZeroAndUnpaidAmountsNeverCreateTransactions() {
        for (amount in listOf(null, 0L, -1L)) {
            assertTrue(LoanDraft("[TEST] no paid money", paidMinor = amount, monthlyPaymentMinor = 100_00,
                payments = listOf(LoanDraftPayment(1, 100_00, null, false))).paidPaymentDrafts(fallback, TimeZone.UTC).isEmpty())
        }
        assertTrue(LoanDraft("[TEST] malformed paid", payments = listOf(LoanDraftPayment(1, 0, null, true)))
            .paidPaymentDrafts(fallback, TimeZone.UTC).isEmpty())
    }

    @Test fun zeroPaidSummaryDoesNotCreateAnInstallmentDraft() {
        val text = """
            [TEST] Loan Details
            Total loan amount PHP 1,200.00
            Loan Tenure 3 months
            Monthly Repayment Details
            1/3, PHP 414.00
            Due Date: 24 Sep 2030
            Amount Paid
            PHP 0.00 out of 200.00
        """.trimIndent()

        val loan = assertNotNull(LoanParser().parse(text))
        assertTrue(loan.paidPaymentDrafts(fallback, TimeZone.UTC).isEmpty())
    }

    @Test fun aPaidRowWithoutADateUsesTheFlaggedFallbackAndRetainsExactMoney() {
        val payment = LoanDraft("[TEST] undated", payments = listOf(LoanDraftPayment(1, Long.MAX_VALUE, null, true)))
            .paidPaymentDrafts(fallback, TimeZone.UTC).single()
        assertEquals(Long.MAX_VALUE, payment.draft.amountMinor)
        assertEquals(fallback, payment.draft.occurredAt)
        assertTrue(payment.reason.contains("Payment date is missing"))
    }
    @Test fun partialPaidScheduleExplainsHowToReconcileAnUnknownHistoricalAmount() {
        val loan = LoanDraft("[TEST] partial", paymentCount = 3,
            payments = listOf(LoanDraftPayment(1, 41_400, null, true)))
        assertNull(loan.previouslyPaidMinor)
        val reason = loan.paidPaymentDrafts(fallback, TimeZone.UTC).single().reason
        assertTrue(reason.contains("If it is not included, link the confirmed payment"))
        assertFalse(reason.contains("These payments are included"))
    }

    @Test fun paidInstallmentReasonFlagsAnAmountNoPrintedTotalChecked() {
        val loan = LoanDraft("[TEST] unchecked", paymentCount = 1, payments = listOf(LoanDraftPayment(1, 41_400, null, true)))
        val note = "The amount is not checked against a printed total."
        assertTrue(loan.paidPaymentDrafts(fallback, TimeZone.UTC).single().reason.contains(note))
        assertFalse(loan.copy(verified = setOf(LoanField.SCHEDULE)).paidPaymentDrafts(fallback, TimeZone.UTC).single().reason.contains(note))
    }

}
