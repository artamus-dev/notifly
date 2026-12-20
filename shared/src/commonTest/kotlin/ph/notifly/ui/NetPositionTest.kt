package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class NetPositionTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 3, 15)
    private fun at(date: LocalDate): Instant = date.atStartOfDayIn(zone)
    private fun row(id: Long, amount: Long, type: TransactionType, date: LocalDate, account: Long, to: Long? = null,
                    status: TransactionStatus = TransactionStatus.CONFIRMED, currency: String = "PHP") =
        Transaction(id = id, title = "[TEST] Row $id", amountMinor = amount, currency = currency, type = type, status = status,
            category = "Other", occurredAt = at(date), sourceApp = null, captureId = null, accountId = account, toAccountId = to)
    private fun trend(accounts: List<Account>, rows: List<Transaction>, debts: List<Debt> = emptyList(),
                      links: List<DebtPayment> = emptyList(), months: Int = 3) =
        netPositionTrend(accounts, rows, debts, links, today, zone, months = months)

    @Test fun pointsAreMonthEndsThenToday() {
        assertEquals(listOf(LocalDate(2025, 12, 31), LocalDate(2026, 1, 31), LocalDate(2026, 2, 28), today), netTrendDates(today, 3))
    }

    @Test fun todayMatchesTheAccountTilesWithLockedArchivedAndCardDebt() {
        val accounts = listOf(
            Account(1, "[TEST] Bank", AccountType.BANK, balanceMinor = 100_000, balanceAsOf = at(LocalDate(2025, 11, 1))),
            Account(2, "[TEST] Card", AccountType.CARD, balanceMinor = 20_000, balanceAsOf = at(LocalDate(2025, 11, 1))),
            Account(3, "[TEST] Savings", AccountType.BANK, balanceMinor = 50_000, balanceAsOf = at(LocalDate(2025, 11, 1)), excludedFromBalance = true),
            Account(4, "[TEST] Old wallet", AccountType.WALLET, balanceMinor = 1_000, balanceAsOf = at(LocalDate(2025, 11, 1)), archived = true),
        )
        val rows = listOf(
            row(1, 5_000, TransactionType.EXPENSE, LocalDate(2026, 1, 10), 2),
            row(2, 30_000, TransactionType.INCOME, LocalDate(2026, 2, 5), 1),
            row(3, 9_999, TransactionType.EXPENSE, LocalDate(2026, 4, 1), 1), // future-dated: already in the tile
            row(4, 7_000, TransactionType.EXPENSE, LocalDate(2026, 2, 6), 1, status = TransactionStatus.NEEDS_REVIEW),
            row(5, 7_000, TransactionType.EXPENSE, LocalDate(2026, 2, 6), 1, currency = "USD"),
        )
        val t = trend(accounts, rows)
        assertEquals(accountBalances(accounts, rows).sumOf { it.netValue }, t.points.last().totalMinor)
        assertFalse(t.points.last().partial)
        // Dec 31: before both confirmed movements. Card debt is subtracted.
        assertEquals(100_000 - 20_000 + 50_000 + 1_000L, t.points.first().totalMinor)
        assertEquals(100_000 - 25_000 + 50_000 + 1_000L, t.points[1].totalMinor)
        assertEquals(NetChange(LocalDate(2025, 12, 31), 30_000 - 5_000 - 9_999, 4), t.change)
    }

    @Test fun accountsCountFromTheirCheckpointOrFirstCountedRow() {
        val accounts = listOf(
            Account(1, "[TEST] Set in Feb", AccountType.BANK, balanceMinor = 10_000, balanceAsOf = at(LocalDate(2026, 2, 1))),
            Account(2, "[TEST] No set balance", AccountType.WALLET),
            Account(3, "[TEST] Empty", AccountType.WALLET),
        )
        val rows = listOf(
            row(1, 99_000, TransactionType.INCOME, LocalDate(2026, 1, 5), 1), // before the checkpoint: never counts
            row(2, 4_000, TransactionType.INCOME, LocalDate(2026, 1, 20), 2),
            row(3, 1_500, TransactionType.TRANSFER, LocalDate(2026, 2, 10), 2, to = 1),
        )
        val t = trend(accounts, rows)
        assertNull(t.items.single { it.key == "a:3" }.coveredFrom)
        assertTrue(t.points.all { it.partial }, "An account with no balance and no rows is never covered")
        assertEquals(emptyMap(), t.points[0].values)
        assertEquals(mapOf("a:2" to 4_000L), t.points[1].values)
        assertEquals(mapOf("a:1" to 11_500L, "a:2" to 2_500L), t.points[2].values)
        assertEquals(listOf(LocalDate(2026, 1, 31), LocalDate(2026, 2, 28), today), t.shown.map { it.date })
        // Like-for-like: only the wallet was covered on Jan 31, so the Feb checkpoint is not growth.
        assertEquals(NetChange(LocalDate(2026, 1, 31), -1_500, 1), t.change)
    }

    @Test fun cardBilledDebtIsNotCountedTwice() {
        val card = Account(2, "[TEST] Card", AccountType.CARD, balanceAsOf = at(LocalDate(2025, 12, 1)))
        val purchase = row(1, 36_000, TransactionType.EXPENSE, LocalDate(2026, 1, 10), 2)
        val plan = Debt(1, "[TEST] Laptop plan", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT, principalMinor = 36_000,
            totalPayableMinor = 36_000, installmentMinor = 3_000, installmentCount = 12, repeat = BillRepeat.MONTHLY,
            firstDueOn = LocalDate(2026, 2, 10), createdAt = at(LocalDate(2026, 1, 10)), cardAccountId = 2)
        val t = trend(listOf(card), listOf(purchase), listOf(plan))
        assertEquals(1, t.items.size)
        assertEquals(-36_000, t.points.last().totalMinor)
    }

    @Test fun borrowedMoneyNetsToItsCostAndPaymentsReduceWhatIsLeft() {
        val bank = Account(1, "[TEST] Bank", AccountType.BANK, balanceAsOf = at(LocalDate(2025, 12, 1)))
        val loan = Debt(1, "[TEST] Loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN, principalMinor = 10_000,
            totalPayableMinor = 11_000, createdAt = at(LocalDate(2026, 1, 5)), disbursementTransactionId = 1)
        val lent = Debt(2, "[TEST] Lent", direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN, principalMinor = 2_000,
            totalPayableMinor = 2_000, createdAt = at(LocalDate(2026, 2, 1)), paidOffAt = at(LocalDate(2026, 3, 1)))
        val rows = listOf(
            row(1, 10_000, TransactionType.INCOME, LocalDate(2026, 1, 5), 1),
            row(2, 4_000, TransactionType.EXPENSE, LocalDate(2026, 2, 10), 1),
            row(3, 4_000, TransactionType.EXPENSE, LocalDate(2026, 2, 20), 1, status = TransactionStatus.NEEDS_REVIEW),
        )
        val links = listOf(DebtPayment(1, 1, 2, at(LocalDate(2026, 2, 10))), DebtPayment(2, 1, 3, at(LocalDate(2026, 2, 20))))
        val t = trend(listOf(bank), rows, listOf(loan, lent), links)
        assertEquals(mapOf("a:1" to 0L), t.points[0].values)
        assertTrue(t.points[0].partial)
        assertEquals(mapOf("a:1" to 10_000L, "d:1" to -11_000L), t.points[1].values)
        assertEquals(-1_000, t.points[1].totalMinor)
        // Pending payment doesn't count; the lent money still counts until it is closed.
        assertEquals(mapOf("a:1" to 6_000L, "d:1" to -7_000L, "d:2" to 2_000L), t.points[2].values)
        assertEquals(mapOf("a:1" to 6_000L, "d:1" to -7_000L, "d:2" to 0L), t.points[3].values)
        assertFalse(t.points[3].partial)
        assertEquals(NetChange(LocalDate(2025, 12, 31), 6_000, 1), t.change)
    }

    @Test fun overpaidDebtCountsAsNothingLeft() {
        val bank = Account(1, "[TEST] Bank", AccountType.BANK, balanceAsOf = at(LocalDate(2025, 12, 1)))
        val loan = Debt(1, "[TEST] Loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN, principalMinor = 1_000,
            totalPayableMinor = 1_000, createdAt = at(LocalDate(2025, 12, 5)))
        val rows = listOf(row(1, 1_500, TransactionType.EXPENSE, LocalDate(2026, 1, 3), 1))
        val t = trend(listOf(bank), rows, listOf(loan), listOf(DebtPayment(1, 1, 1, at(LocalDate(2026, 1, 3)))))
        assertEquals(0L, t.points.last().values["d:1"])
    }

    @Test fun accountTrendFollowsTheTileAndOmitsUncoveredMonths() {
        val card = Account(2, "[TEST] Card", AccountType.CARD, balanceMinor = 1_000, balanceAsOf = at(LocalDate(2026, 1, 15)))
        val rows = listOf(row(1, 2_000, TransactionType.EXPENSE, LocalDate(2026, 2, 1), 2), row(2, 500, TransactionType.TRANSFER, LocalDate(2026, 3, 1), 1, to = 2))
        val balance = accountBalances(listOf(card), rows).single()
        assertEquals(listOf(null, 1_000L, 3_000L, 2_500L), accountTrend(balance, rows, today, zone, months = 3).map { it.second })
        assertEquals(balance.estimate, 2_500)
    }
}
