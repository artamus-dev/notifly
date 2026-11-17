package ph.notifly.domain.model

import kotlinx.datetime.*
import kotlin.test.*
import kotlin.time.Instant

class ReconciliationTest {
    private val day = LocalDate(2026, 11, 16)
    private val zone = TimeZone.of("Asia/Manila")
    private val anchor = Instant.parse("2026-11-15T16:00:00Z")
    private val account = Account(1, "[TEST] Wallet", AccountType.WALLET, balanceMinor = 100_000, balanceAsOf = anchor)
    private fun row(id: Long, amount: Long = 1000, status: TransactionStatus = TransactionStatus.CONFIRMED,
        type: TransactionType = TransactionType.EXPENSE, at: Instant = Instant.parse("2026-11-16T01:00:00Z")) =
        Transaction(id, "[TEST] Entry", amount, type = type, status = status, category = "Other", occurredAt = at,
            sourceApp = null, captureId = null, accountId = 1)

    @Test fun cutoffAndAnchorAreStrictAndReviewDoesNotMoveBalance() {
        val rows = listOf(row(1), row(2, status = TransactionStatus.NEEDS_REVIEW),
            row(3, at = anchor), row(4, at = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)),
            row(5, status = TransactionStatus.DUPLICATE), row(6).copy(currency = "USD"))
        val result = compareAccount(account, rows, emptyList(), day, zone, 99_000, setOf(1))
        assertEquals(99_000, result.record.ledgerMinor)
        assertEquals(listOf(1L), result.confirmed.map { it.id })
        assertEquals(listOf(2L), result.review.map { it.id })
        assertEquals(2, result.excluded)
        assertTrue(result.record.reconciled)
        assertEquals("Asia/Manila", result.record.zone)
        assertEquals(100_000, account.balanceMinor)
    }

    @Test fun transferMatchesArePerAccountAndFeeOnlyLeavesTheSource() {
        val transfer = row(1, 10_000, type = TransactionType.TRANSFER).copy(toAccountId = 2, feeMinor = 500)
        val source = compareAccount(account, listOf(transfer), emptyList(), day, zone, 89_500, setOf(1)).record
        val destination = account.copy(id = 2, balanceMinor = 0)
        val result = compareAccount(destination, listOf(transfer), emptyList(), day, zone, 10_000, emptySet()).record
        assertTrue(source.reconciled)
        assertFalse(result.reconciled)
        assertEquals(10_000, result.ledgerMinor)
        assertEquals(10_000, compareAccount(destination.copy(type = AccountType.CARD, balanceMinor = 20_000),
            listOf(transfer), emptyList(), day, zone, 10_000, setOf(1)).record.ledgerMinor)
    }

    @Test fun zeroDifferenceStillNeedsManualMatchesAndPendingCannotBeMatched() {
        val result = compareAccount(account, listOf(row(1)), emptyList(), day, zone, 99_000, emptySet()).record
        assertEquals(0, result.differenceMinor)
        assertFalse(result.reconciled)
        assertFalse(compareAccount(account, listOf(row(1)), emptyList(), day, zone, 0, setOf(1)).record.reconciled)
        assertFailsWith<IllegalArgumentException> {
            compareAccount(account, listOf(row(1, status = TransactionStatus.NEEDS_REVIEW)), emptyList(), day, zone, 100_000, setOf(1))
        }
    }

    @Test fun nextComparisonOnlyMatchesNewPeriodButKeepsFullFinancialEvidence() {
        val first = compareAccount(account, listOf(row(1)), emptyList(), day, zone, 99_000, setOf(1)).record.copy(id = 1)
        val nextRow = row(2, at = Instant.fromEpochMilliseconds(first.endMillis))
        val next = compareAccount(account, listOf(row(1), nextRow), listOf(first), day.plus(1, DateTimeUnit.DAY), zone, 98_000, setOf(2))
        assertEquals(listOf(2L), next.confirmed.map { it.id })
        assertEquals(2, next.record.evidence.size)
        assertTrue(next.record.reconciled)
        assertEquals(first.endMillis, next.record.startMillis)
        val changed = compareAccount(account, listOf(row(1), nextRow), listOf(first.copy(changed = true)),
            day.plus(1, DateTimeUnit.DAY), zone, 98_000, emptySet())
        assertEquals(2, changed.confirmed.size)
        assertFailsWith<IllegalArgumentException> {
            compareAccount(account, listOf(row(1)), listOf(first), day.minus(1, DateTimeUnit.DAY), zone, 100_000, emptySet())
        }
    }

    @Test fun daylightSavingsUsesFollowingMidnightAndOverflowFails() {
        val ny = TimeZone.of("America/New_York")
        val dst = LocalDate(2026, 3, 8)
        val start = dst.atStartOfDayIn(ny)
        val result = compareAccount(account.copy(balanceAsOf = start), emptyList(), emptyList(), dst, ny, 100_000, emptySet()).record
        assertEquals(23 * 60 * 60 * 1000L, result.endMillis - start.toEpochMilliseconds())
        assertFailsWith<IllegalArgumentException> {
            compareAccount(account.copy(balanceMinor = Long.MAX_VALUE), listOf(row(1, type = TransactionType.INCOME)), emptyList(), day, zone, 0, emptySet())
        }
        assertFailsWith<IllegalArgumentException> {
            compareAccount(account.copy(balanceMinor = Long.MAX_VALUE), emptyList(), emptyList(), day, zone, -2, emptySet())
        }
    }
}
