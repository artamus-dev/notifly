package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class PurchaseAdjustmentPersistenceTest {
    @Test fun exclusionIsScopedToOneMissionAndSurvivesTransactionUndo() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val at = Instant.parse("2026-01-10T12:00:00Z")
            val purchase = Transaction(title = "[TEST] Groceries", amountMinor = 999L, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "Food", occurredAt = at, accountId = 1,
                sourceApp = null, captureId = null)
            val id = repo.upsert(purchase)
            suspend fun addMission(name: String) = db.plannerDao().upsertTodo(Todo(title = name, period = TodoPeriod.MONTHLY,
                kind = TodoKind.SPEND_TOTAL, targetMinor = 1000, startedOn = kotlinx.datetime.LocalDate(2026, 1, 1),
                createdAt = at).toEntity())
            val first = addMission("[TEST] First mission")
            val second = addMission("[TEST] Second mission")
            repo.setMissionExcluded(first, id, true)
            repo.setMissionExcluded(second, id, true)
            repo.setMissionExcluded(second, id, false)
            val undo = repo.deleteRecoverably(listOf(requireNotNull(repo.byId(id))))
            assertEquals(emptyList(), repo.observeMissionExclusions().first())
            undo()
            assertEquals(listOf(MissionTransactionExclusion(first, id)), repo.observeMissionExclusions().first())
            val planner = ph.notifly.data.repository.PlannerRepositoryImpl(db.plannerDao())
            val restoreMission = planner.deleteTodoRecoverably(requireNotNull(planner.todo(first)))
            assertEquals(emptyList(), repo.observeMissionExclusions().first())
            restoreMission()
            assertEquals(listOf(MissionTransactionExclusion(first, id)), repo.observeMissionExclusions().first())
            repo.setMissionExcluded(first, id, false)
            assertEquals(emptyList(), repo.observeMissionExclusions().first())
        } finally {
            db.close()
        }
    }

    @Test fun crossAccountRefundAndRepaymentRetainExactCashAndNetSpending() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val january = Instant.parse("2026-01-10T12:00:00Z")
            val february = Instant.parse("2026-02-02T12:00:00Z")
            val purchase = Transaction(title = "[TEST] Dinner", amountMinor = 100_001L, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "Dining", occurredAt = january, accountId = 1,
                sourceApp = null, captureId = null)
            val purchaseId = repo.upsert(purchase)
            val debtId = repo.sharePurchase(purchaseId, Debt(name = "[TEST] Dinner", counterparty = "[TEST] Friend",
                direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN, principalMinor = 40_001L,
                totalPayableMinor = 40_001L, createdAt = january))
            assertEquals(1, repo.observeAll().first().size)
            val credit = purchase.copy(accountId = 2, occurredAt = february, type = TransactionType.INCOME)
            val reimbursementId = repo.upsert(credit.copy(title = "[TEST] Repayment", amountMinor = 40_001L))
            db.debtDao().link(debtId, reimbursementId, february.toEpochMilliseconds())
            val refundId = repo.upsert(credit.copy(title = "[TEST] Refund", amountMinor = 30_001L))
            repo.linkPurchaseRefund(purchaseId, refundId, personalMinor = 10_000L, friendMinor = 20_001L)
            val returnId = repo.upsert(purchase.copy(title = "[TEST] Return", occurredAt = february, amountMinor = 20_001L))
            db.debtDao().linkSharedReturn(debtId, returnId, february.toEpochMilliseconds(), null)

            val rows = repo.observeAll().first()
            val net = personalSpendingRows(rows, repo.observePurchaseShares().first(), repo.observePurchaseRefunds().first(),
                db.debtDao().observePayments().first().map { it.toDomain() }).single()
            assertEquals(50_000L, net.amountMinor)
            assertEquals(january, net.occurredAt)
            assertEquals(-50_000L, repo.observeConfirmedNetMinor().first())
            assertEquals(2L, repo.byId(refundId)?.accountId)
            assertEquals(february, repo.byId(refundId)?.occurredAt)
            db.validatePurchaseAdjustments()
            assertFailsWith<IllegalArgumentException> {
                db.debtDao().linkSharedReturn(debtId, purchaseId, february.toEpochMilliseconds(), 1)
            }
            assertFailsWith<IllegalArgumentException> {
                repo.sharePurchase(returnId, Debt(name = "[TEST] Overlap", direction = DebtDirection.OWED_TO_ME,
                    kind = DebtKind.OPEN, principalMinor = 1, totalPayableMinor = 1, createdAt = february))
            }

            assertFailsWith<IllegalArgumentException> {
                repo.atomically {
                    val excess = repo.upsert(credit.copy(title = "[TEST] Excess refund", amountMinor = 50_001L))
                    repo.linkPurchaseRefund(purchaseId, excess, 50_001L, 0)
                }
            }
            assertEquals(rows, repo.observeAll().first())
        } finally {
            db.close()
        }
    }
}
