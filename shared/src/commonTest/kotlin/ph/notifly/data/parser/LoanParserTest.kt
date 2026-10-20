package ph.notifly.data.parser

import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.LoanDraft
import ph.notifly.domain.model.LoanDraftPayment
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

    @Test fun principalLayoutsAreReconciledBeforeAcceptingAnAmount() {
        for ((other, expected) in listOf("PHP 1,300.00" to null, "PHP 1,200.00" to 120_000L)) {
            for (second in listOf("Total loan amount $other", "Total loan amount\n$other", "$other\nTotal loan amount", "PHP 1,200.00\nTotal loan amount\n$other")) {
                val text = "[TEST] Loan Details\nPHP 1,200.00\nTotal loan amount\nLoan Tenure 3 months\n$second"
                assertEquals(expected, assertNotNull(parser.parse(text)).principalMinor, text)
            }
        }
    }

}
