package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.*
import org.junit.Test
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class LoanReviewTest {
    @Test fun exactScheduleIsReviewedRestoredAndSavedWithoutMovingMoney() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val transactions = DemoTransactions()
        val before = transactions.observeAll().first()
        val loan = LoanDraft("[TEST] SLoan", principalMinor = 120_000, monthlyPaymentMinor = 41_400, paymentCount = 3,
            startedOn = LocalDate(2030, 8, 24), fees = mapOf("Admin fee" to 0),
            verified = setOf(LoanField.PRINCIPAL, LoanField.MONTHLY_PAYMENT, LoanField.PAYMENT_COUNT, LoanField.SCHEDULE),
            verifiedFees = setOf("Admin fee"), payments = listOf(
                LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
                LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
                LoanDraftPayment(3, 41_401, LocalDate(2030, 11, 24), false)))
        val saved = SavedStateHandle()
        val editor = DebtEditorModel(debts, transactions, 0, savedState = saved, initialDraft = loan.toDebtReviewDraft(paidPaymentDrafts = 1))
        try {
            runCurrent()
            assertTrue(editor.state.value.reviewingLoan)
            assertEquals(1, editor.state.value.paidPaymentDrafts)
            assertEquals(124_201L, editor.state.value.totalMinor)
            assertEquals("414.00", editor.state.value.paidBefore)
            assertTrue(editor.state.value.note.contains("Start date: 2030-08-24"))
            val restored = DebtEditorModel(debts, transactions, 0, savedState = saved)
            try {
                runCurrent()
                assertEquals(editor.state.value, restored.state.value)
                restored.save(); runCurrent()
                val debt = debts.observeDebts().first().single { it.name == loan.name }
                assertEquals(124_201L, debt.totalPayableMinor)
                assertEquals(41_400L, debt.paidBeforeMinor)
                val final = DebtStatus(debt.copy(paidBeforeMinor = 82_800), emptyList()).nextDue!!
                assertEquals(41_401L, final.amountMinor)
                assertEquals(LocalDate(2030, 11, 24), final.dueOn)
                assertEquals(before, transactions.observeAll().first())
                val reopened = DebtEditorModel(debts, transactions, debt.id)
                try {
                    runCurrent()
                    assertEquals(124_201L, reopened.state.value.totalMinor)
                } finally { reopened.viewModelScope.cancel() }
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun partialStatementRequiresOriginalPrincipalAndFirstInstallmentDate() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val before = debts.observeDebts().first()
        val loan = LoanDraft("[TEST] GLoan", paymentPrincipalMinor = 5_025, monthlyPaymentMinor = 6_555,
            totalPayableMinor = 118_000, paidMinor = 13_110, paymentCount = 18, nextDueOn = LocalDate(2030, 11, 10))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft())
        try {
            runCurrent()
            assertEquals("", editor.state.value.principal)
            assertFalse(editor.state.value.firstDueConfirmed)
            editor.save(); runCurrent()
            assertNotNull(editor.state.value.principalError)
            assertEquals(before, debts.observeDebts().first())
            editor.edit(principal = "1000.00")
            editor.state.value.unverified.toList().forEach(editor::acknowledge)
            editor.save(); runCurrent()
            assertTrue(editor.state.value.error!!.contains("first installment"))
            assertEquals(before, debts.observeDebts().first())
            editor.confirmFirstDue(LocalDate(2030, 1, 10))
            editor.save(); runCurrent()
            val debt = debts.observeDebts().first().single { it.name == loan.name }
            assertEquals(LocalDate(2030, 1, 10), debt.firstDueOn)
            assertTrue(debt.note.contains("Principal in this payment: 50.25 PHP"))
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }
    @Test fun partialScheduleRequiresAnExplicitTotalInsteadOfExtrapolatingPayments() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val before = debts.observeDebts().first()
        val loan = LoanDraft("[TEST] partial", principalMinor = 120_000, monthlyPaymentMinor = 41_400,
            paymentCount = 3, payments = listOf(LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true)))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft(paidPaymentDrafts = 1))
        try {
            runCurrent()
            assertEquals("", editor.state.value.paidBefore)
            assertEquals(1, editor.state.value.paidPaymentDrafts)
            assertTrue(editor.state.value.note.contains("If it is not included, link the confirmed payment"))
            assertEquals("", editor.state.value.total)
            editor.save(); runCurrent()
            assertEquals("Enter the total to repay from your loan documents.", editor.state.value.totalError)
            assertEquals(before, debts.observeDebts().first())
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun coveredCountAgreesWithTheFinalInstallmentAtTheExactTotal() {
        val debt = Debt(name = "[TEST] cents", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
            principalMinor = 120_000, totalPayableMinor = 124_201, installmentMinor = 41_400,
            installmentCount = 3, createdAt = kotlin.time.Instant.fromEpochMilliseconds(0))
        for ((paid, expected) in listOf(124_200L to 2, 124_201L to 3, 124_202L to 3)) {
            val status = DebtStatus(debt.copy(paidBeforeMinor = paid), emptyList())
            assertEquals(expected, status.coveredCount())
            assertEquals(expected == 3, status.installmentCovered(2))
        }
    }

    private val reviewed = LoanDraft("[TEST] verify", principalMinor = 120_000, monthlyPaymentMinor = 41_400, paymentCount = 3,
        totalPayableMinor = 124_200, fees = mapOf("Admin fee" to 1_200))
    private val allVerified = setOf(LoanField.PRINCIPAL, LoanField.TOTAL_PAYABLE, LoanField.MONTHLY_PAYMENT, LoanField.PAYMENT_COUNT)
    private fun stateOf(loan: LoanDraft) = DebtEditorState().withSavedDraft(loan.toDebtReviewDraft())

    @Test fun readAmountsAreUnverifiedUnlessAPrintedTotalConfirmedThem() {
        assertEquals(setOf(DebtField.PRINCIPAL, DebtField.TOTAL, DebtField.INSTALLMENT, DebtField.COUNT, DebtField.FEE),
            stateOf(reviewed).unverified)
        assertEquals(emptySet(), stateOf(reviewed.copy(verified = allVerified, verifiedFees = setOf("Admin fee"))).unverified)
    }

    @Test fun scheduleContradictionShowsBothTotalsAndTheFeeInclusiveOne() {
        val message = stateOf(LoanDraft("[TEST] clash", contradictions = listOf(
            LoanContradiction(LoanContradiction.Kind.SCHEDULE_TOTAL, 1_341_400, 1_200_000, withFeesMinor = 1_250_000)))).contradictions.single()
        assertTrue(message.contains("₱13,414.00"), message)
        assertTrue(message.contains("₱12,000.00"), message)
        assertTrue(message.contains("₱12,500.00 with fees"), message)
    }

    @Test fun uncheckedScheduleRowsAreMarkedAndVerifiedOnesAreNot() {
        val loan = LoanDraft("[TEST] rows", paymentCount = 1, payments = listOf(LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true)))
        val marker = "(not checked against a printed total)"
        fun line(l: LoanDraft) = stateOf(l).note.lines().single { it.startsWith("Payment 1:") }
        assertTrue(line(loan).endsWith(marker))
        assertFalse(line(loan.copy(verified = setOf(LoanField.SCHEDULE))).contains("not checked"))
    }

    @Test fun saveIsBlockedUntilAnUnverifiedAmountIsAcknowledged() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val before = debts.observeDebts().first()
        val loan = reviewed.copy(verified = allVerified - LoanField.PRINCIPAL, verifiedFees = setOf("Admin fee"))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft())
        try {
            runCurrent()
            assertEquals(setOf(DebtField.PRINCIPAL), editor.state.value.unverified)
            editor.save(); runCurrent()
            assertEquals("Confirm this matches the image, or correct it.", editor.state.value.principalError)
            assertEquals("Confirm or correct the highlighted amounts.", editor.state.value.error)
            assertEquals(before, debts.observeDebts().first())
            editor.acknowledge(DebtField.PRINCIPAL)
            assertNull(editor.state.value.principalError)
            editor.confirmFirstDue(LocalDate(2030, 9, 24))
            editor.save(); runCurrent()
            assertEquals(120_000L, debts.observeDebts().first().single { it.name == loan.name }.principalMinor)
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun reformattingAnAmountIsNotAcknowledgmentButChangingItIs() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val editor = DebtEditorModel(DemoDebts(), DemoTransactions(), 0, initialDraft = reviewed.toDebtReviewDraft())
        try {
            runCurrent()
            assertEquals("1200.00", editor.state.value.principal)
            editor.edit(principal = "1200")
            editor.edit(principal = "1200.00")
            assertTrue(DebtField.PRINCIPAL in editor.state.value.unverified)
            editor.edit(principal = "1300.00")
            assertFalse(DebtField.PRINCIPAL in editor.state.value.unverified)
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun hiddenInstallmentFieldsDoNotBlockAnOpenBalance() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val loan = reviewed.copy(verified = setOf(LoanField.PRINCIPAL, LoanField.TOTAL_PAYABLE), verifiedFees = setOf("Admin fee"))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft())
        try {
            runCurrent()
            assertEquals(setOf(DebtField.INSTALLMENT, DebtField.COUNT), editor.state.value.unverified)
            editor.edit(kind = DebtKind.OPEN)
            editor.save(); runCurrent()
            val debt = debts.observeDebts().first().single { it.name == loan.name }
            assertEquals(DebtKind.OPEN, debt.kind)
            assertEquals(124_200L, debt.totalPayableMinor)
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun savedDraftKeepsUnverifiedContradictionsAndImageHandle() {
        val state = DebtEditorState(unverified = setOf(DebtField.PRINCIPAL, DebtField.FEE),
            contradictions = listOf("[TEST] one", "[TEST] two"), imageHandle = "h")
        val restored = DebtEditorState().withSavedDraft(state.toSavedDraft())
        assertEquals(state.unverified, restored.unverified)
        assertEquals(state.contradictions, restored.contradictions)
        assertEquals("h", restored.imageHandle)
    }
}
