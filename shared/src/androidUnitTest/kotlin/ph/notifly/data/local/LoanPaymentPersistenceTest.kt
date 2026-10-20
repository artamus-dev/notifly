package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.share.recordLoanPayments
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@RunWith(RobolectricTestRunner::class)
class LoanPaymentPersistenceTest {
    @Test fun paidRowsStayPendingCanBeDiscardedAndReplaysNeverRecreateDeletedDrafts() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val now = Clock.System.now()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val loan = LoanDraft("[TEST] SLoan", principalMinor = 120_000, paymentCount = 3,
                payments = listOf(LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
                    LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
                    LoanDraftPayment(3, 41_399, LocalDate(2030, 11, 24), false)))
            val debt = Debt(name = loan.name, direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
                principalMinor = 120_000, totalPayableMinor = 124_199, paidBeforeMinor = 41_400,
                installmentMinor = 41_400, installmentCount = 3, repeat = BillRepeat.MONTHLY,
                firstDueOn = LocalDate(2030, 9, 24), createdAt = now)
            val debtId = db.debtDao().save(debt.toEntity())
            assertEquals(1, captures.recordLoanPayments(loan, now, now, TimeZone.UTC, "[TEST] image", "[TEST] private OCR"))
            assertEquals(0, captures.recordLoanPayments(loan, now, now, TimeZone.UTC, "[TEST] image", "[TEST] private OCR"))
            val draft = db.ledgerDao().drafts().single()
            assertEquals(41_400L, draft.amountMinor)
            assertNull(draft.accountId)
            assertNull(draft.inbound)
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
            val capture = captures.observeLog().first().single()
            assertEquals(CaptureResult.NEEDS_REVIEW, capture.result)
            assertNull(capture.body, "OCR retention is off")
            assertTrue(capture.reason.contains("not a verified payment date"))
            assertTrue(capture.reason.contains("Discard this draft if already recorded"))

            val transactionId = db.ledgerDao().confirmDraft(draft.id, Transaction(title = draft.title,
                amountMinor = draft.amountMinor, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
                category = DEBT_PAYMENTS_CATEGORY, occurredAt = draft.toDomain().occurredAt, sourceApp = null, captureId = null, accountId = 1).toEntity())
            assertEquals("CONFIRMED", db.transactionDao().byId(transactionId)!!.status)
            assertTrue(db.debtDao().observePayments().first().isEmpty())
            assertEquals(41_400L, db.debtDao().byId(debtId)!!.paidBeforeMinor)
            assertEquals(82_799L, DebtStatus(db.debtDao().byId(debtId)!!.toDomain(), emptyList()).remainingMinor)

            val summary = LoanDraft("[TEST] GLoan", paidMinor = 13_110, monthlyPaymentMinor = 6_555, paymentCount = 18)
            assertEquals(1, captures.recordLoanPayments(summary, now, now, TimeZone.UTC, "[TEST] second image", "[TEST] summary OCR"))
            val summaryDraft = db.ledgerDao().drafts().single()
            assertTrue(summaryDraft.title.contains("summary"))
            assertEquals(13_110L, summaryDraft.amountMinor)
            db.ledgerDao().deleteDraft(summaryDraft.id)
            assertTrue(db.ledgerDao().drafts().isEmpty())
            assertEquals(0, captures.recordLoanPayments(summary, now, now, TimeZone.UTC, "[TEST] second image", "[TEST] summary OCR"))
            assertEquals(1, db.transactionDao().observeAll().first().size)
            assertEquals(41_400L, db.debtDao().byId(debtId)!!.paidBeforeMinor)
        } finally { db.close() }
    }
}
