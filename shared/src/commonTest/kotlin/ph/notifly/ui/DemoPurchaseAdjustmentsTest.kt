package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.domain.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock

class DemoPurchaseAdjustmentsTest {
    private val now = Clock.System.now()
    private fun transaction(id: Long, type: TransactionType, amount: Long) = Transaction(id = id, title = "[TEST] $id", amountMinor = amount,
        type = type, status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = now, sourceApp = null, captureId = null, accountId = 1)

    @Test fun shareRefundRepaymentAndReturnUseLiveTransactions() = runTest {
        val debts = DemoDebts()
        val repo = DemoTransactions(listOf(transaction(1, TransactionType.EXPENSE, 10_000)), debts = debts)
        val debt = Debt(name = "[TEST] purchase", counterparty = "[TEST] friend", direction = DebtDirection.OWED_TO_ME,
            kind = DebtKind.OPEN, principalMinor = 4_000, totalPayableMinor = 4_000, createdAt = now)
        val debtId = repo.sharePurchase(1, debt)
        assertEquals(1, repo.observeAll().first().size)
        val payment = repo.upsert(transaction(0, TransactionType.INCOME, 3_000))
        debts.link(debtId, payment)
        val receipt = repo.upsert(transaction(0, TransactionType.INCOME, 2_000))
        repo.linkPurchaseRefund(1, receipt, 0, 2_000)
        val returned = repo.upsert(transaction(0, TransactionType.EXPENSE, 1_000))
        debts.linkSharedReturn(debtId, returned)
        assertFailsWith<IllegalArgumentException> { repo.unlinkPurchaseRefund(receipt) }
        assertFailsWith<IllegalArgumentException> { debts.unlink(payment) }
        debts.unlink(returned)
        repo.unlinkPurchaseRefund(receipt)
        debts.unlink(payment)
        debts.delete(debtId)
        assertEquals(emptyList(), repo.observePurchaseShares().first())
    }

    @Test fun invalidRefundLeavesNoLinkAndExclusionsAreReversible() = runTest {
        val repo = DemoTransactions(listOf(transaction(1, TransactionType.EXPENSE, 100), transaction(2, TransactionType.INCOME, 101)))
        assertFailsWith<IllegalArgumentException> { repo.linkPurchaseRefund(1, 2, 101, 0) }
        assertEquals(emptyList(), repo.observePurchaseRefunds().first())
        assertFailsWith<IllegalArgumentException> {
            repo.atomically {
                val receipt = repo.upsert(transaction(0, TransactionType.INCOME, 101))
                repo.linkPurchaseRefund(1, receipt, 101, 0)
            }
        }
        assertEquals(listOf(1L, 2L), repo.observeAll().first().map { it.id }.sorted())
        repo.setMissionExcluded(3, 1, true)
        repo.setMissionExcluded(3, 1, true)
        assertEquals(1, repo.observeMissionExclusions().first().size)
        repo.setMissionExcluded(3, 1, false)
        assertEquals(emptyList(), repo.observeMissionExclusions().first())
    }

    @Test fun purchaseAndReturnRolesCannotOverlapInEitherOrder() = runTest {
        val debts = DemoDebts()
        val repo = DemoTransactions(listOf(transaction(1, TransactionType.EXPENSE, 10_000),
            transaction(2, TransactionType.EXPENSE, 500), transaction(3, TransactionType.EXPENSE, 500),
            transaction(4, TransactionType.INCOME, 2_000), transaction(5, TransactionType.INCOME, 3_000),
            transaction(6, TransactionType.INCOME, 100), transaction(7, TransactionType.EXPENSE, 500),
            transaction(8, TransactionType.INCOME, 100)), debts = debts)
        fun debt(amount: Long) = Debt(name = "[TEST] shared", direction = DebtDirection.OWED_TO_ME,
            kind = DebtKind.OPEN, principalMinor = amount, totalPayableMinor = amount, createdAt = now)
        val debtId = repo.sharePurchase(1, debt(4_000))
        debts.link(debtId, 4)
        repo.linkPurchaseRefund(1, 5, 0, 3_000)
        // A return cannot reuse the purchase, even when the balance would otherwise allow it.
        assertFailsWith<IllegalArgumentException> { debts.linkSharedReturn(debtId, 1, 100) }
        repo.sharePurchase(2, debt(100))
        assertFailsWith<IllegalArgumentException> { debts.linkSharedReturn(debtId, 2, 100) }
        repo.linkPurchaseRefund(7, 8, 100, 0)
        assertFailsWith<IllegalArgumentException> { debts.linkSharedReturn(debtId, 7, 100) }
        debts.linkSharedReturn(debtId, 3, 100)
        assertFailsWith<IllegalArgumentException> { repo.sharePurchase(3, debt(100)) }
        assertFailsWith<IllegalArgumentException> { repo.linkPurchaseRefund(3, 6, 100, 0) }
    }

    @Test fun nonPesoPurchasesCannotBeSharedOrRefunded() = runTest {
        val usd = transaction(1, TransactionType.EXPENSE, 10_000).copy(currency = "USD")
        val receipt = transaction(2, TransactionType.INCOME, 2_000).copy(currency = "USD")
        val repo = DemoTransactions(listOf(usd, receipt), debts = DemoDebts())
        val debt = Debt(name = "[TEST] purchase", counterparty = "[TEST] friend", direction = DebtDirection.OWED_TO_ME,
            kind = DebtKind.OPEN, principalMinor = 4_000, totalPayableMinor = 4_000, createdAt = now)
        assertFailsWith<IllegalArgumentException> { repo.sharePurchase(1, debt) }
        assertFailsWith<IllegalArgumentException> { repo.linkPurchaseRefund(1, 2, 2_000, 0) }
    }
}
