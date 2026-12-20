package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class CurrencyIsolationTest {
    private val zone = TimeZone.UTC
    private val peso = Account(1, "[TEST] Peso", AccountType.BANK)
    private val dollar = Account(2, "[TEST] Dollar", AccountType.WALLET, currency = "USD")
    private val yen = Account(3, "[TEST] Yen", AccountType.BANK, currency = "JPY")

    private fun row(id: Long, account: Long, minor: Long, currency: String = "PHP", type: TransactionType = TransactionType.EXPENSE,
                    status: TransactionStatus = TransactionStatus.CONFIRMED, day: String = "2026-09-10") =
        Transaction(id = id, title = "[TEST] $id", amountMinor = minor, currency = currency, type = type, status = status, category = "Food",
            occurredAt = LocalDate.parse(day).atTime(LocalTime(12, 0)).toInstant(zone), sourceApp = null, captureId = null, accountId = account)

    private val rows = listOf(
        row(1, 1, 1_000), row(2, 1, 50_000, type = TransactionType.INCOME),
        row(3, 2, 2_500, "USD"), row(4, 2, 100_000, "USD", TransactionType.INCOME),
        row(5, 3, 30_000, "JPY", TransactionType.INCOME), row(6, 3, 4_000, "JPY"),
        row(7, 1, 777, "USD"), // mismatched with its account: never counted
    )

    @Test fun accountBalanceMovesOnlyWithRowsInItsOwnCurrency() {
        val balances = accountBalances(listOf(peso, dollar, yen), rows).associate { it.account.id to it.estimate }
        assertEquals(49_000L, balances[1])
        assertEquals(97_500L, balances[2])
        assertEquals(26_000L, balances[3])
    }

    @Test fun pesoTotalsLeaveOtherCurrenciesOut() {
        val balances = accountBalances(listOf(peso, dollar, yen), rows)
        assertEquals(49_000L, balances.countedNet())
        assertEquals(0L, balances.lockedNet())
        assertEquals(listOf("JPY" to 26_000L, "USD" to 97_500L), balances.otherCurrencyNet())
    }

    @Test fun otherCurrencyLineSumsPerCurrencyAndSkipsArchivedAndLocked() {
        val second = dollar.copy(id = 4, name = "[TEST] Dollar 2")
        val archived = dollar.copy(id = 5, name = "[TEST] Old", archived = true)
        val locked = yen.copy(id = 6, name = "[TEST] Locked yen", excludedFromBalance = true)
        val balances = listOf(AccountBalance(dollar, 1_000), AccountBalance(second, 250), AccountBalance(archived, 9_999),
            AccountBalance(locked, 777), AccountBalance(peso, 5))
        assertEquals(listOf("USD" to 1_250L), balances.otherCurrencyNet())
        assertEquals(5L, balances.countedNet())
    }

    @Test fun pendingNetCountsPesoRowsOnly() {
        val pending = listOf(row(1, 1, 300, status = TransactionStatus.NEEDS_REVIEW), row(2, 2, 900, "USD", status = TransactionStatus.NEEDS_REVIEW))
        assertEquals(-300L, pendingNet(pending, accountBalances(listOf(peso, dollar), emptyList())))
    }

    @Test fun spendableEstimateIgnoresOtherCurrencyAccounts() {
        val accounts = listOf(peso, dollar)
        assertEquals(listOf(peso), spendingAccounts(accounts, emptySet()))
        val today = LocalDate.parse("2030-11-12")
        val result = spendableEstimate(PaySchedule.MonthDays(listOf(15, 30), WeekendRule.AS_SCHEDULED), accounts,
            mapOf(1L to 1_000_000L, 2L to 9_000_000L), emptyList(), { _, _ -> emptyList() }, emptyList(), emptyList(),
            listOf(row(1, 2, 400, "USD", status = TransactionStatus.NEEDS_REVIEW)), emptySet(), today)
        val estimate = assertIs<SpendableEstimate.Estimate>(result)
        assertEquals(1_000_000L, estimate.balanceMinor)
        assertEquals(0, estimate.pendingCount)
        assertEquals(0L, estimate.pendingMinor)
    }

    @Test fun budgetProgressAndWidgetLeftCountPesosOnly() {
        val today = LocalDate(2026, 9, 26)
        val config = FinancialConfiguration(monthlyCapMinor = 10_000)
        val mixed = listOf(row(1, 1, 1_000), row(2, 2, 5_000_000, "USD"), row(3, 3, 700_000, "JPY"))
        val progress = budgetProgress(mixed, emptyList(), emptyList(), config, null, today, zone)
        assertEquals(1_000L, progress.cap!!.spentMinor)
        assertEquals(1_000L, progress.spend.flow.spent)
        val left = budgetLeft(mixed, emptyList(), PaySchedule.MonthDays(listOf(1), WeekendRule.AS_SCHEDULED), 10_000, today, zone)
        assertEquals(1_000L, left.spentMinor)
    }

    @Test fun routineWeeklySummaryAndMoneyFormattingUseTheRowsCurrency() {
        assertEquals("USD 25.00", money(2_500, "USD"))
        assertEquals("JPY 30,000", money(30_000, "JPY"))
        assertEquals("₱25.00", money(2_500))
        assertEquals(listOf(rows[0], rows[1]), rows.filter { it.accountId == 1L }.inCurrency().take(2))
    }
}
