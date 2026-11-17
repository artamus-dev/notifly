package ph.notifly.data.parser

import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.LoanContradiction
import ph.notifly.domain.model.LoanDraft
import ph.notifly.domain.model.LoanDraftPayment
import ph.notifly.domain.model.LoanField
import kotlin.test.*

class LoanParserTest {
    private val parser = LoanParser()
    private val sloan = """
        [TEST] Loan Details
        PHP 1,200.00
        Total loan amount
        Start Date 24 Aug 2030
        Loan Tenure 3 months
        Admin Fee PHP 10.00
        Total Interest Amount PHP 30.01
        Monthly Interest Rate 1.25%
        Total Processing Fee PHP 2.00
        Monthly Processing Fee % 0.00%
        Monthly Repayment Details
        3/3, PHP 414.01 Unpaid
        Due Date: 24 Nov 2030
        2/3, PHP 414.00
        Due Date: 24 Oct 2030 Unpaid
        1/3, PHP 414.00 Paid
        Due Date: 24 Sep 2030
    """.trimIndent()
    private val gloan = """
        [TEST] GLoan
        Lender [TEST] Financing
        Interest Rate 1.99%
        Loan Due on November 10, 2030
        PHP 65.55
        Breakdown of Charges
        Principal Amount PHP 50.25
        Interest Due 15.30
        (Interest Rate: 1.59%)
        Penalties Due 0.00
        Previous Balance 0.00
        Total Amount Due PHP 65.55
        Amount Paid
        PHP 131.10 out of 1,180.00
        Payment Schedule
        2 of 18 paid. Pay now!
    """.trimIndent()

    @Test fun sloanReadsExactDatedScheduleAndSeparateFees() {
        val draft = assertNotNull(parser.parse(sloan, "Shopee"))
        assertEquals("SLoan", draft.name)
        assertEquals(120_000L, draft.principalMinor)
        assertEquals(LocalDate(2030, 8, 24), draft.startedOn)
        assertEquals(3, draft.paymentCount)
        assertEquals(41_400L, draft.monthlyPaymentMinor)
        assertEquals(124_201L, draft.scheduleTotalMinor)
        assertEquals(41_400L, draft.previouslyPaidMinor)
        assertEquals(1_200L, draft.feeMinor)
        assertEquals(3_001L, draft.interestMinor)
        assertEquals(listOf(true, false, false), draft.payments.map { it.paid })
        assertEquals(LocalDate(2030, 11, 24), draft.payments.last().dueOn)
    }

    @Test fun gloanKeepsCurrentPrincipalSeparateAndLeavesOriginalAndFirstDateUnknown() {
        val draft = assertNotNull(parser.parse(gloan))
        assertEquals("GLoan", draft.name)
        assertNull(draft.principalMinor)
        assertEquals(5_025L, draft.paymentPrincipalMinor)
        assertEquals(6_555L, draft.monthlyPaymentMinor)
        assertEquals(118_000L, draft.totalPayableMinor)
        assertEquals(13_110L, draft.previouslyPaidMinor)
        assertEquals(18, draft.paymentCount)
        assertEquals(LocalDate(2030, 11, 10), draft.nextDueOn)
        assertNull(draft.startedOn)
        assertNull(draft.feeMinor)
        assertEquals(0L, draft.fees["Penalties due"])
        assertTrue(draft.payments.isEmpty())
    }

    @Test fun amountsAreNeverRepairedAndConflictsStayMissing() {
        assertNull(parser.parse(sloan.replace("1,200.00", "1,2OO.00"), "Shopee")!!.principalMinor)
        assertNull(parser.parse(sloan + "\nAdmin Fee PHP 11.00", "Shopee")!!.fees["Admin fee"])
        assertNull(parser.parse(sloan + "\nLoan Tenure 4 months", "Shopee")!!.paymentCount)
        assertNull(parser.parse(sloan.replace("PHP 1,200.00", "1200"), "Shopee")!!.principalMinor)
        assertNull(parser.parse(sloan.replace("PHP", "USD"), "Shopee"))
        assertNull(parser.parse("x".repeat(4097) + sloan))
        assertFalse(parser.isLoan("[TEST] Payment successful Amount PHP 10.00"))
    }

    @Test fun missingOrDuplicatePaymentsCannotSupplyACompleteTotal() {
        val missing = parser.parse(sloan.replace("3/3, PHP 414.01 Unpaid", ""), "Shopee")!!
        assertNull(missing.scheduleTotalMinor)
        assertNull(missing.previouslyPaidMinor)
        val duplicate = parser.parse(sloan + "\n1/3, PHP 414.00 Paid\nDue Date: 24 Sep 2030", "Shopee")!!
        assertTrue(duplicate.payments.isEmpty())
        assertNull(duplicate.scheduleTotalMinor)
        assertNull(LoanDraft("[TEST] overflow", paymentCount = 2, payments = listOf(
            LoanDraftPayment(1, Long.MAX_VALUE, null, true), LoanDraftPayment(2, 1, null, true))).scheduleTotalMinor)
    }
    @Test fun amountPaidSummaryDoesNotBecomeAnInstallmentStatus() {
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

        val payment = assertNotNull(parser.parse(text)).payments.single()
        assertNull(payment.paid)
    }
    @Test fun sourceHintAndTwoColumnLenderWorkWhenTheProductBannerWasNotRead() {
        val text = gloan.replace("[TEST] GLoan", "[TEST]")
            .replace("Lender [TEST] Financing", "Loan Account ID Lender\nTEST00000 [TEST] Financing")
        val draft = assertNotNull(parser.parse(text, "GCash"))
        assertEquals("GLoan", draft.name)
        assertEquals("[TEST] Financing", draft.lender)
        assertEquals("1.99%", draft.rates["Interest rate"])
        assertEquals("1.59%", draft.rates["Interest due rate"])
    }

    @Test fun scheduleMayIncludeOrExcludeFeesButMustMatchPrincipalPlusInterest() {
        val noFees = sloan.replace("Admin Fee PHP 10.00", "Admin Fee PHP 0.00")
            .replace("Total Processing Fee PHP 2.00", "Total Processing Fee PHP 0.00")
            .replace("414.01", "410.01").replace("414.00", "410.00")
        val draft = assertNotNull(parser.parse(noFees, "Shopee"))
        assertEquals(120_000L, draft.principalMinor)
        assertEquals(123_001L, draft.scheduleTotalMinor)
        assertEquals(41_000L, draft.previouslyPaidMinor)
    }

    @Test fun scheduleThatDisagreesWithItsTermsLeavesEveryAmountInvolvedMissing() {
        // A peso sign read as a leading 1, on an installment row and on the principal.
        for (misread in listOf(sloan.replace("3/3, PHP 414.01", "3/3, PHP 1414.01"), sloan.replace("PHP 1,200.00", "PHP 11,200.00"))) {
            val draft = assertNotNull(parser.parse(misread, "Shopee"))
            assertNull(draft.principalMinor)
            assertNull(draft.interestMinor)
            assertNull(draft.feeMinor)
            assertTrue(draft.payments.isEmpty())
            assertNull(draft.scheduleTotalMinor)
            assertNull(draft.previouslyPaidMinor)
            assertNull(draft.monthlyPaymentMinor)
            assertEquals(3, draft.paymentCount)
            assertEquals(LocalDate(2030, 8, 24), draft.startedOn)
            assertEquals("1.25%", draft.rates["Monthly interest rate"])
        }
    }

    @Test fun partialScheduleRowAboveTheWholeLoanLeavesEveryAmountInvolvedMissing() {
        val partial = sloan.replace("3/3, PHP 414.01 Unpaid", "").replace("2/3, PHP 414.00", "")
        assertEquals(listOf(1), assertNotNull(parser.parse(partial, "Shopee")).payments.map { it.number })
        val draft = assertNotNull(parser.parse(partial.replace("1/3, PHP 414.00 Paid", "1/3, PHP 1414.00 Paid"), "Shopee"))
        assertTrue(draft.payments.isEmpty())
        assertNull(draft.principalMinor)
        assertNull(draft.interestMinor)
        assertNull(draft.monthlyPaymentMinor)
    }

    @Test fun chargeBreakdownThatDisagreesWithTotalDueLeavesEveryChargeMissing() {
        val draft = assertNotNull(parser.parse(gloan.replace("Total Amount Due PHP 65.55", "Total Amount Due PHP 165.55")))
        assertNull(draft.paymentPrincipalMinor)
        assertNull(draft.interestMinor)
        assertNull(draft.monthlyPaymentMinor)
        assertNull(draft.fees["Penalties due"])
        assertNull(draft.fees["Previous balance"])
        assertEquals(118_000L, draft.totalPayableMinor)
        assertEquals(LocalDate(2030, 11, 10), draft.nextDueOn)
    }

    @Test fun paidAmountAboveTotalPayableLeavesBothMissing() {
        val draft = assertNotNull(parser.parse(gloan.replace("PHP 131.10 out of 1,180.00", "PHP 1,311.00 out of 1,180.00")))
        assertNull(draft.paidMinor)
        assertNull(draft.totalPayableMinor)
        assertNull(draft.previouslyPaidMinor)
        assertEquals(6_555L, draft.monthlyPaymentMinor)
    }

    @Test fun principalLayoutsAreReconciledBeforeAcceptingAnAmount() {
        for ((other, expected) in listOf("PHP 1,300.00" to null, "PHP 1,200.00" to 120_000L)) {
            for (second in listOf("Total loan amount $other", "Total loan amount\n$other", "$other\nTotal loan amount", "PHP 1,200.00\nTotal loan amount\n$other")) {
                val text = "[TEST] Loan Details\nPHP 1,200.00\nTotal loan amount\nLoan Tenure 3 months\n$second"
                assertEquals(expected, assertNotNull(parser.parse(text)).principalMinor, text)
            }
        }
    }

    @Test fun completeScheduleThatMatchesItsPrintedTermsVerifiesWhatItConfirmed() {
        val draft = assertNotNull(parser.parse(sloan, "Shopee"))
        assertEquals(setOf(LoanField.PRINCIPAL, LoanField.INTEREST, LoanField.SCHEDULE, LoanField.PAYMENT_COUNT, LoanField.MONTHLY_PAYMENT), draft.verified)
        assertEquals(setOf("Admin fee", "Total processing fee"), draft.verifiedFees)
        assertTrue(draft.contradictions.isEmpty())
    }

    @Test fun misreadPesoInCompleteScheduleReportsScheduleTotalContradiction() {
        val draft = assertNotNull(parser.parse(sloan.replace("3/3, PHP 414.01", "3/3, PHP 1414.01"), "Shopee"))
        assertEquals(listOf(LoanContradiction(LoanContradiction.Kind.SCHEDULE_TOTAL, 224_201L, 123_001L, 124_201L)), draft.contradictions)
        assertNull(draft.principalMinor)
        assertTrue(draft.verified.isEmpty())
        assertTrue(draft.verifiedFees.isEmpty())
    }

    @Test fun partialScheduleBelowTheBoundKeepsValuesButVerifiesNothing() {
        val partial = sloan.replace("3/3, PHP 414.01 Unpaid", "").replace("2/3, PHP 414.00", "")
            .replace("PHP 1,200.00", "PHP 12,000.00").replace("1/3, PHP 414.00 Paid", "1/3, PHP 1414.00 Paid")
        val draft = assertNotNull(parser.parse(partial, "Shopee"))
        assertEquals(listOf(141_400L), draft.payments.map { it.amountMinor })
        assertEquals(141_400L, draft.monthlyPaymentMinor)
        assertEquals(1_200_000L, draft.principalMinor)
        assertTrue(draft.verified.isEmpty())
        assertTrue(draft.verifiedFees.isEmpty())
        assertTrue(draft.contradictions.isEmpty())
    }

    @Test fun partialRowAboveTheWholeLoanReportsPaymentNumber() {
        val partial = sloan.replace("3/3, PHP 414.01 Unpaid", "").replace("2/3, PHP 414.00", "")
            .replace("1/3, PHP 414.00 Paid", "1/3, PHP 1414.00 Paid")
        val draft = assertNotNull(parser.parse(partial, "Shopee"))
        assertEquals(listOf(LoanContradiction(LoanContradiction.Kind.PAYMENT_ABOVE_LOAN, 141_400L, 124_201L, payment = 1)), draft.contradictions)
        assertTrue(draft.verified.isEmpty())
    }

    @Test fun matchingChargeBreakdownVerifiesChargesButNotPaidOrTotalPayable() {
        val draft = assertNotNull(parser.parse(gloan))
        assertEquals(setOf(LoanField.PAYMENT_PRINCIPAL, LoanField.MONTHLY_PAYMENT, LoanField.INTEREST), draft.verified)
        assertEquals(setOf("Penalties due", "Previous balance"), draft.verifiedFees)
        assertFalse(LoanField.PAID in draft.verified)
        assertFalse(LoanField.TOTAL_PAYABLE in draft.verified)
        assertTrue(draft.contradictions.isEmpty())
    }

    @Test fun chargeMismatchReportsChargesContradiction() {
        val draft = assertNotNull(parser.parse(gloan.replace("Total Amount Due PHP 65.55", "Total Amount Due PHP 165.55")))
        assertEquals(listOf(LoanContradiction(LoanContradiction.Kind.CHARGES, 6_555L, 16_555L)), draft.contradictions)
        assertTrue(draft.verified.isEmpty())
        assertTrue(draft.verifiedFees.isEmpty())
    }

    @Test fun paidAboveTotalReportsContradictionAndVerifiesNeitherAmount() {
        val draft = assertNotNull(parser.parse(gloan.replace("PHP 131.10 out of 1,180.00", "PHP 1,311.00 out of 1,180.00")))
        assertEquals(listOf(LoanContradiction(LoanContradiction.Kind.PAID_ABOVE_TOTAL, 131_100L, 118_000L)), draft.contradictions)
        assertFalse(LoanField.PAID in draft.verified)
        assertFalse(LoanField.TOTAL_PAYABLE in draft.verified)
    }

    @Test fun screenWithNoPrintedTotalVerifiesNothing() {
        val text = "[TEST] Loan Details\nTotal loan amount PHP 1,200.00\nLoan Tenure 3 months\nMonthly Repayment Details\n1/3, PHP 414.00\nAmount Paid\nPHP 0.00 out of 200.00"
        val draft = assertNotNull(parser.parse(text))
        assertEquals(120_000L, draft.principalMinor)
        assertTrue(draft.verified.isEmpty())
        assertTrue(draft.verifiedFees.isEmpty())
        assertTrue(draft.contradictions.isEmpty())
    }

    @Test fun malformedPrincipalStaysNullAndUnverified() {
        val draft = assertNotNull(parser.parse(sloan.replace("1,200.00", "1,2OO.00"), "Shopee"))
        assertNull(draft.principalMinor)
        assertTrue(draft.verified.isEmpty())
        assertTrue(draft.contradictions.isEmpty())
    }
}
