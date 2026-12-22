package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class FeeInsightsTest {
    private val zone = TimeZone.UTC
    private val start = LocalDate(2026, 10, 1)
    private val end = LocalDate(2026, 10, 31)
    private val categories = listOf(
        Category(1, "Food", TransactionType.EXPENSE),
        Category(2, "Card interest and fees", TransactionType.EXPENSE, countsAsFees = true),
        Category(3, "Annual fee", TransactionType.EXPENSE, parentId = 2),
        Category(4, "Interest", TransactionType.INCOME),
    )

    private fun row(id: Long, amount: Long, category: String = "Card interest and fees", categoryId: Long? = 2, account: Long = CARD,
                    type: TransactionType = TransactionType.EXPENSE, status: TransactionStatus = TransactionStatus.CONFIRMED,
                    fee: Long = 0, on: String = "2026-10-10") =
        Transaction(id = id, title = "[TEST] $id", amountMinor = amount, type = type, status = status, category = category,
            occurredAt = Instant.parse("${on}T12:00:00Z"), sourceApp = null, captureId = null, accountId = account, categoryId = categoryId, feeMinor = fee,
            toAccountId = if (type == TransactionType.TRANSFER) 9 else null)

    private fun groups(rows: List<Transaction>, linked: Set<Long> = emptySet(), list: List<Category> = categories) =
        feeGroups(rows, list, setOf(CARD), linked, start, end, zone)
    private fun totals(rows: List<Transaction>, linked: Set<Long> = emptySet()) = groups(rows, linked).associate { it.kind to it.total }

    @Test fun everyFeeLandsInOneGroupAndPrincipalNever() {
        val rows = listOf(row(1, 500_000, "Transfer", null, BANK, TransactionType.TRANSFER, fee = 1_500),
            // A transfer filed under a marked category still gives only its fee, once.
            row(2, 700_000, type = TransactionType.TRANSFER, account = BANK, fee = 2_500),
            row(3, 15_001), row(4, 250_000, "Annual fee", 3), row(5, 9_999, account = BANK), row(6, 88_800, "Food", 1),
            row(7, 40_000, "Transfer", null, BANK, TransactionType.TRANSFER))
        assertEquals(mapOf(FeeKind.TRANSFER to 4_000L, FeeKind.CARD to 265_001L, FeeKind.OTHER to 9_999L), totals(rows))
        val sources = groups(rows).flatMap { it.sources }
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), sources.map { it.id }.sorted())
        assertEquals(rangeInsights(rows, start, end, zone).categories.single { it.category == TRANSFER_FEES }.spent, totals(rows)[FeeKind.TRANSFER])
    }

    @Test fun onlyConfirmedRowsInsideTheSpanCount() {
        val rows = listOf(row(1, 100, status = TransactionStatus.NEEDS_REVIEW), row(2, 200, status = TransactionStatus.DUPLICATE),
            row(3, 300, on = "2026-09-30"), row(4, 400, on = "2026-11-01"), row(5, 500, on = "2026-10-01"), row(6, 600, on = "2026-10-31"),
            row(7, 700, "Interest", 4, BANK, TransactionType.INCOME))
        assertEquals(listOf(6L, 5L), groups(rows).single().sources.map { it.id })
        assertEquals(emptyList(), groups(emptyList()))
    }

    @Test fun debtRepaymentsAreLeftOutButATransferFeeStays() {
        val rows = listOf(row(1, 185_000, account = BANK), row(2, 1_000), row(3, 5_000, type = TransactionType.TRANSFER, fee = 1_500))
        assertEquals(mapOf(FeeKind.TRANSFER to 1_500L, FeeKind.CARD to 1_000L), totals(rows, linked = setOf(1L)))
    }

    @Test fun rowsWithoutACategoryIdMatchByExpenseNameOnly() {
        assertEquals(700L, totals(listOf(row(1, 700, "card interest AND fees", null)))[FeeKind.CARD])
        // An ID that points elsewhere wins over a stale name.
        assertTrue(groups(listOf(row(1, 700, "Card interest and fees", 1))).isEmpty())
        assertTrue(groups(listOf(row(1, 700)), list = categories.map { it.copy(countsAsFees = false) }).isEmpty())
        // Archiving a category keeps its history counted.
        assertEquals(700L, groups(listOf(row(1, 700)), list = categories.map { it.copy(archived = true) }).single().total)
    }

    @Test fun aLinkedReversalLowersTheChargeItReturned() {
        val charge = row(1, 50_000)
        val reversal = row(2, 20_000, "Refunds", null, type = TransactionType.INCOME, on = "2026-10-20")
        val net = personalSpendingRows(listOf(charge, reversal), emptyList(), listOf(PurchaseRefund(1, 2, 20_000, 0)))
        assertEquals(mapOf(FeeKind.CARD to 30_000L), totals(net))
        val waived = personalSpendingRows(listOf(charge, reversal.copy(amountMinor = 50_000)), emptyList(), listOf(PurchaseRefund(1, 2, 50_000, 0)))
        assertTrue(groups(waived).isEmpty())
    }

    @Test fun plannedCostsCoverOnlyUnpaidDebtsWithACostYouOwe() {
        fun debt(id: Long, name: String, total: Long = 120_000, fee: Long = 0, upfront: Boolean = false, direction: DebtDirection = DebtDirection.I_OWE,
                 paidOff: Boolean = false) = Debt(id, name, direction = direction, kind = DebtKind.OPEN, principalMinor = 100_000, totalPayableMinor = total,
            feeMinor = fee, feeUpfront = upfront, paidOffAt = if (paidOff) Instant.fromEpochSeconds(1) else null, createdAt = Instant.fromEpochSeconds(0))
        val statuses = listOf(debt(1, "Zed", fee = 5_000), debt(2, "Alpha", total = 100_000, fee = 3_000, upfront = true), debt(3, "Free", total = 100_000),
            debt(4, "Lent", direction = DebtDirection.OWED_TO_ME), debt(5, "Closed", paidOff = true)).map { DebtStatus(it, emptyList()) }
        assertEquals(listOf("Alpha" to 3_000L, "Zed" to 20_000L), plannedDebtCosts(statuses).map { it.name to it.extraCostMinor })
    }

    @Test fun demoShowsATransferFeeAndACardCharge() = runTest {
        val rows = demoRows()
        val ledger = DemoLedger(DemoTransactions(rows))
        val from = LocalDate(2000, 1, 1)
        val groups = feeGroups(rows.inCurrency(), ledger.observeCategories().first(), setOf(3L), emptySet(), from, LocalDate(2100, 1, 1), zone)
        assertEquals(mapOf(FeeKind.TRANSFER to 1_500L, FeeKind.CARD to 18_550L), groups.associate { it.kind to it.total })
    }

    private companion object { const val BANK = 1L; const val CARD = 2L }
}
