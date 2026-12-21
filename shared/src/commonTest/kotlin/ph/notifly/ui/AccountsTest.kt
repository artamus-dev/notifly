package ph.notifly.ui

import kotlin.test.*
import kotlin.time.Instant
import ph.notifly.domain.model.*

class AccountsTest {
    @Test fun creditUtilizationUsesConfirmedDebtAndHandlesLimitsWithoutOverflow() {
        val card = Account(2, "Card", AccountType.CARD, creditLimitMinor = 10000)
        fun percent(debt: Long, limit: Long = 10000) = AccountBalance(card.copy(creditLimitMinor = limit), debt).creditUtilizationPercent
        assertEquals(35, percent(3599))
        assertEquals(0, percent(-100))
        assertEquals(100, percent(10000))
        assertEquals(125, percent(12500))
        assertEquals(1000, percent(Long.MAX_VALUE, 1))
        assertEquals(100, percent(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(99, percent(Long.MAX_VALUE - 1, Long.MAX_VALUE))
        assertNull(AccountBalance(card.copy(creditLimitMinor = null), 100).creditUtilizationPercent)
        assertFailsWith<IllegalArgumentException> { card.copy(creditLimitMinor = 0).validate() }
        assertFailsWith<IllegalArgumentException> { card.copy(type = AccountType.BANK).validate() }
        val pending = Transaction(id = 1, title = "Pending", amountMinor = 5000, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Instant.fromEpochMilliseconds(1000),
            sourceApp = null, captureId = null, accountId = 2)
        assertEquals(0, accountBalances(listOf(card), listOf(pending)).single().creditUtilizationPercent)
        assertEquals(50, accountBalances(listOf(card), listOf(pending.copy(status = TransactionStatus.CONFIRMED))).single().creditUtilizationPercent)
    }

    @Test fun cardDebtSplitsUnbilledInstallmentsFromTheRestWithoutChangingUtilization() {
        val card = AccountBalance(Account(2, "[TEST] Card", AccountType.CARD, creditLimitMinor = 5_000_000), 1_200_000)
        assertEquals(CardDebtSplit(unbilledMinor = 900_000, billedMinor = 300_000), card.debtSplit(900_000))
        assertEquals(24, card.creditUtilizationPercent)
        // Paid down past the plan: the unbilled part can't exceed the debt, so nothing billed shows as negative.
        assertEquals(CardDebtSplit(500_000, 0), card.copy(estimate = 500_000).debtSplit(900_000))
        assertNull(card.debtSplit(null))
        assertNull(card.debtSplit(0))
        assertNull(AccountBalance(Account(1, "[TEST] Wallet", AccountType.WALLET), 1_000).debtSplit(500))
    }

    @Test fun pendingNetIgnoresReviewRowsOnLockedAccounts() {
        val open = AccountBalance(Account(1, "[TEST] Open", AccountType.WALLET), 0)
        val locked = AccountBalance(Account(2, "[TEST] Locked", AccountType.WALLET, excludedFromBalance = true), 0)
        fun row(id: Long, account: Long, type: TransactionType, minor: Long, status: TransactionStatus = TransactionStatus.NEEDS_REVIEW) =
            Transaction(id = id, title = "[TEST] row", amountMinor = minor, type = type, status = status, category = "Other",
                occurredAt = Instant.fromEpochMilliseconds(1000), sourceApp = null, captureId = null, accountId = account)
        val rows = listOf(row(1, 1, TransactionType.EXPENSE, 300), row(2, 1, TransactionType.INCOME, 1000),
            row(3, 2, TransactionType.EXPENSE, 5000), row(4, 1, TransactionType.EXPENSE, 700, TransactionStatus.CONFIRMED))
        assertEquals(700L, pendingNet(rows, listOf(open, locked)))
        assertEquals(-4300L, pendingNet(rows, listOf(open)))
    }

    @Test fun indexedBalancesMatchIndependentAccountScans() {
        val random = kotlin.random.Random(411)
        val accounts = (1L..80L).map { id ->
            Account(id, "[TEST] $id", AccountType.entries[(id % AccountType.entries.size).toInt()],
                balanceMinor = id * 117, balanceAsOf = Instant.fromEpochMilliseconds(id % 7))
        }.let { it + it.first().copy(balanceAsOf = Instant.fromEpochMilliseconds(9)) }
        val rows = (1L..10_000L).map { id ->
            Transaction(id = id, title = "[TEST] row", amountMinor = random.nextLong(1, 100_000),
                type = TransactionType.entries[random.nextInt(TransactionType.entries.size)],
                status = TransactionStatus.entries[random.nextInt(TransactionStatus.entries.size)],
                category = "Other", occurredAt = Instant.fromEpochMilliseconds(random.nextLong(0, 15)),
                sourceApp = null, captureId = null, accountId = random.nextLong(1, 86),
                toAccountId = random.nextLong(1, 86), currency = if (id % 9 == 0L) "USD" else "PHP", feeMinor = id % 100)
        } + listOf(row(1, 990, TransactionType.TRANSFER, to = 1).copy(feeMinor = 17),
            row(999, 320, TransactionType.TRANSFER, to = 2))
        val expected = accounts.map { account ->
            val movement = rows.filter { it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" && it.occurredAt > account.balanceAsOf }
                .sumOf { accountMovement(it, account) }
            AccountBalance(account, account.balanceMinor + if (account.type == AccountType.CARD) -movement else movement)
        }
        assertEquals(expected, accountBalances(accounts, rows))
        assertEquals(emptyList(), accountBalances(emptyList(), rows))
        assertEquals(accounts.map { AccountBalance(it, it.balanceMinor) }, accountBalances(accounts, emptyList()))
    }

    @Test fun homeOrderReconcilesWithoutChangingBalancesOrVisibility() {
        val accounts = listOf(
            AccountBalance(Account(1, "Alpha", AccountType.BANK), -50L),
            AccountBalance(Account(2, "Beta", AccountType.WALLET, archived = true), 100L),
            AccountBalance(Account(3, "New account", AccountType.CARD), 500L))
        // No saved order: the card first, then by name.
        assertEquals(listOf(3L, 1L, 2L), homeAccountOrder(accounts, emptyList()).map { it.account.id })
        assertEquals(listOf(2L, 1L, 3L), homeAccountOrder(accounts, listOf(9L, 2L, 2L, 1L)).map { it.account.id })
        assertEquals(listOf(accounts[1], accounts[2]), homeAccountOrder(accounts.drop(1), listOf(2L, 1L)))
        assertEquals(emptyList(), homeAccountOrder(emptyList(), listOf(2L, 1L)))
        assertEquals(accounts.take(1), homeAccountOrder(accounts.take(1), listOf(2L, 1L)))
    }
    private val at = Instant.fromEpochMilliseconds(1000)
    private fun row(account: Long, amount: Long, type: TransactionType, status: TransactionStatus = TransactionStatus.CONFIRMED,
        to: Long? = null, time: Long = 2000) = Transaction(title = "Test", amountMinor = amount,
        type = type, status = status, category = "Other", occurredAt = Instant.fromEpochMilliseconds(time),
        sourceApp = null, captureId = null, accountId = account, toAccountId = to)
    private val bank = Account(1, "Bank", AccountType.BANK, balanceMinor = 10000, balanceAsOf = at)
    private val card = Account(2, "Card", AccountType.CARD, balanceMinor = 5000, balanceAsOf = at)

    @Test fun debtPurchasesRefundsPaymentsAndPending() {
        val rows = listOf(row(2, 1000, TransactionType.EXPENSE), row(2, 200, TransactionType.INCOME),
            row(1, 2000, TransactionType.TRANSFER, to = 2), row(2, 99999, TransactionType.EXPENSE, TransactionStatus.NEEDS_REVIEW))
        val balances = accountBalances(listOf(bank, card), rows)
        assertEquals(listOf(8000L, 3800L), balances.map { it.estimate })
        assertEquals(4200L, balances.sumOf { it.netValue })
        assertEquals(5000L, accountBalances(listOf(bank, card), emptyList()).sumOf { it.netValue })
    }
    @Test fun lockedAccountsLeaveTheHeadlineButNotTheirOwnEstimate() {
        val savings = Account(3, "Savings", AccountType.BANK, balanceMinor = 50000, balanceAsOf = at, excludedFromBalance = true)
        val rows = listOf(row(1, 1000, TransactionType.EXPENSE), row(3, 2000, TransactionType.INCOME),
            row(1, 4000, TransactionType.TRANSFER, to = 3), row(3, 99999, TransactionType.INCOME, TransactionStatus.NEEDS_REVIEW))
        val balances = accountBalances(listOf(bank, card, savings), rows)
        assertEquals(listOf(5000L, 5000L, 56000L), balances.map { it.estimate })
        assertEquals(0L, balances.countedNet())
        assertEquals(56000L, balances.lockedNet())
        assertEquals(balances.sumOf { it.netValue }, balances.countedNet() + balances.lockedNet())
        assertEquals(0L, accountBalances(listOf(bank), emptyList()).lockedNet())
        assertEquals(10000L, accountBalances(listOf(bank), emptyList()).countedNet())
    }
    @Test fun automaticOrderPutsCardsFirstAndLockedAccountsLastByName() {
        fun tile(id: Long, name: String, type: AccountType, locked: Boolean = false) =
            AccountBalance(Account(id, name, type, excludedFromBalance = locked), 0L)
        val accounts = listOf(tile(1, "savings", AccountType.BANK, locked = true), tile(2, "Wallet", AccountType.WALLET),
            tile(3, "Zeta card", AccountType.CARD), tile(4, "alpha bank", AccountType.BANK), tile(5, "Bravo card", AccountType.CARD),
            tile(6, "Emergency", AccountType.BANK, locked = true))
        assertEquals(listOf(5L, 3L, 4L, 2L, 6L, 1L), homeAccountOrder(accounts, emptyList()).map { it.account.id })
        // A saved order wins; accounts it doesn't know follow the automatic order after it.
        assertEquals(listOf(2L, 1L, 5L, 3L, 4L, 6L), homeAccountOrder(accounts, listOf(2L, 1L)).map { it.account.id })
    }
    @Test fun cardDebtCannotBeLocked() {
        assertFailsWith<IllegalArgumentException> { card.copy(excludedFromBalance = true).validate() }
        bank.copy(excludedFromBalance = true).validate()
    }
    @Test fun transferFeeLeavesOnlyTheOriginAccount() {
        val other = Account(3, "Other bank", AccountType.BANK, balanceMinor = 0, balanceAsOf = at)
        val balances = accountBalances(listOf(bank, other), listOf(row(1, 2000, TransactionType.TRANSFER, to = 3).copy(feeMinor = 1500)))
        assertEquals(listOf(6500L, 2000L), balances.map { it.estimate })
    }
    @Test fun reconciliationExcludesEarlierAndEqualTimesAndAllowsNegativeCredit() {
        val rows = listOf(row(1, 9999, TransactionType.EXPENSE, time = 999), row(1, 9999, TransactionType.EXPENSE, time = 1000),
            row(1, 300, TransactionType.INCOME), row(2, 6000, TransactionType.INCOME))
        val balances = accountBalances(listOf(bank, card), rows)
        assertEquals(10300L, balances[0].estimate)
        assertEquals(-1000L, balances[1].estimate)
    }
    @Test fun deletionAndEditingRecomputeInsteadOfAccumulatingDrift() {
        val expense = row(1, 1000, TransactionType.EXPENSE)
        assertEquals(9000L, accountBalances(listOf(bank), listOf(expense)).single().estimate)
        assertEquals(9500L, accountBalances(listOf(bank), listOf(expense.copy(amountMinor = 500))).single().estimate)
        assertEquals(10000L, accountBalances(listOf(bank), emptyList()).single().estimate)
    }
    @Test fun printedLastFourReadsWhatAccountMatchingKeysOn() {
        assertEquals("4949", printedLastFour("Visa 4949 charged P10"))
        assertEquals("4949", printedLastFour("JCB card ending in 4949 charged P10"))
        assertEquals("5678", printedLastFour("Acct no. 12345678 debited PHP 10"))
        assertEquals("1234", printedLastFour("Account ending 1234 debited PHP 10"))
        assertNull(printedLastFour("You paid PHP 10 at Sample Diner"))
    }
    @Test fun accountMatchingNeverGuessesAcrossIdentifiers() {
        val a = bank.copy(lastFour = "1234", linkedApps = setOf("bank"))
        val b = card.copy(lastFour = "5678", linkedApps = setOf("bank"))
        assertEquals(a, resolveAccount(listOf(a, b), "bank", "Account ending 1234 debited PHP 10"))
        assertNull(resolveAccount(listOf(a, b), "bank", "You paid PHP 10"))
        assertNull(resolveAccount(listOf(a), "bank", "Card ending 5678 charged PHP 10"))
        assertNull(resolveAccount(listOf(a.copy(archived = true)), "bank", "You paid PHP 10"))
        assertEquals(a, resolveAccount(listOf(a), "bank", "You paid PHP 10"))
        assertNull(resolveAccount(listOf(a), "other", "Account ending 1234 debited PHP 10"))
    }
    @Test fun cardNetworkAndLastFourResolveWithoutAnAppLink() {
        val mastercard = card.copy(cardType = "Mastercard", lastFour = "4949")
        val visa = card.copy(id = 3, cardType = "Visa", lastFour = "4949")
        val body = "Your Mastercard 4949 has been charged P420.69 for booking TEST-123"
        assertEquals(mastercard, resolveAccount(listOf(mastercard, visa), "test.grab", body))
        assertNull(resolveAccount(listOf(mastercard.copy(archived = true), visa), "test.grab", body))
        assertNull(resolveAccount(listOf(mastercard, mastercard.copy(id = 4)), "test.grab", body))
        assertNull(resolveAccount(listOf(visa), "test.grab", body))
        assertNull(resolveAccount(listOf(mastercard), "test.grab", "Card ending 4949 charged P420.69"))
        assertNull(resolveAccount(listOf(mastercard), "test.grab", body, primaryFallback = false))
    }

    @Test fun networkEvidenceOverridesLinkedFallbackAndRejectsConflicts() {
        val mastercard = card.copy(cardType = "Mastercard", lastFour = "4949")
        val visa = card.copy(id = 3, cardType = "Visa", lastFour = "4949", linkedApps = setOf("test.grab"))
        for (network in listOf("Mastercard", "MasterCard", "mastercard")) {
            assertEquals(mastercard, resolveAccount(listOf(mastercard, visa), "test.grab", "Your $network 4949 charged P10"))
        }
        assertNull(resolveAccount(listOf(visa), "test.grab", "Your Mastercard 4949 charged P10"))
        for (network in listOf("Visa", "JCB", "American Express", "UnionPay", "Diners Club", "Discover")) {
            val account = mastercard.copy(cardType = network)
            assertEquals(account, resolveAccount(listOf(account), "test.grab", "Your $network ending in 4949 charged P10"))
        }
        assertNull(resolveAccount(listOf(mastercard), "test.grab", "Your Mastercard 49490 charged P10"))
        assertNull(resolveAccount(listOf(mastercard), "test.grab", "Booking Mastercard reference 4949 cost P10"))
    }

    @Test fun transferSeparatesSourceAndDestinationIdentifiers() {
        val a = bank.copy(lastFour = "1234", linkedApps = setOf("bank"))
        val b = card.copy(lastFour = "5678", linkedApps = setOf("bank"))
        assertEquals(a to b, resolveTransactionAccounts(listOf(a, b), "bank",
            "Transferred PHP 10 from your account ending 1234 to your card ending 5678", TransactionType.TRANSFER, false))
        assertEquals(a to b, resolveTransactionAccounts(listOf(a, b), "bank",
            "Received PHP 10 from your account ending 1234 to your card ending 5678", TransactionType.TRANSFER, true))
        val wallet = bank.copy(name = "Wallet", linkedApps = setOf("wallet"), lastFour = null)
        assertEquals(wallet to b, resolveTransactionAccounts(listOf(wallet, b), "wallet",
            "Sent PHP 10 to your card ending 5678", TransactionType.TRANSFER, false))
    }

    @Test fun captureNeverResolvesToANonPesoAccount() {
        val peso = bank.copy(id = 1, name = "Peso bank", lastFour = "9999", linkedApps = setOf("bank"))
        val usd = bank.copy(id = 2, name = "Dollar savings", lastFour = "1234", currency = "USD", linkedApps = emptySet(), primaryApps = emptySet())
        assertNull(resolveAccount(listOf(peso, usd), "bank", "Account ending 1234 debited PHP 10"))
        assertNull(resolveAccount(listOf(usd), "bank", "Dollar savings debited PHP 10"))
        val (from, to) = resolveTransactionAccounts(listOf(peso, usd), "bank",
            "Transferred PHP 10 from your account ending 9999 to Dollar savings", TransactionType.TRANSFER, false)
        assertEquals(peso, from)
        assertNull(to)
        assertNull(resolveTransactionAccounts(listOf(usd), "bank", "Account ending 1234 debited PHP 10", TransactionType.EXPENSE, false).first)
    }

    @Test fun historyKeepsTheAccountsRowsWithRunningBalancesAndASetBalanceMarker() {
        val other = Account(3, "Other bank", AccountType.BANK)
        // Newest first, as the repository supplies them.
        val rows = listOf(
            row(1, 700, TransactionType.EXPENSE, TransactionStatus.NEEDS_REVIEW, time = 5000).copy(id = 6),
            row(3, 2000, TransactionType.TRANSFER, to = 1, time = 4000).copy(id = 5),
            row(1, 500, TransactionType.TRANSFER, to = 3, time = 3000).copy(id = 4, feeMinor = 15),
            row(3, 9999, TransactionType.EXPENSE, time = 2500).copy(id = 3),
            row(1, 300, TransactionType.INCOME, time = 2000).copy(id = 2),
            row(1, 4000, TransactionType.EXPENSE, time = 1000).copy(id = 1))
        val balance = accountBalances(listOf(bank, other), rows).first()
        assertEquals(10000L + 2000 - 515 + 300, balance.estimate)
        val history = accountHistory(balance, rows)
        assertEquals(listOf(
            AccountHistoryItem.Row(rows[0], -700, null),
            AccountHistoryItem.Row(rows[1], 2000, 11785),
            AccountHistoryItem.Row(rows[2], -515, 9785),
            AccountHistoryItem.Row(rows[4], 300, 10300),
            AccountHistoryItem.BalanceSet(10000, at),
            AccountHistoryItem.Row(rows[5], -4000, null)), history)
        // Without a set balance every confirmed row counts and the oldest walks back to zero.
        val unset = accountBalances(listOf(Account(1, "Bank", AccountType.BANK)), rows).single()
        val unsetHistory = accountHistory(unset, rows).filterIsInstance<AccountHistoryItem.Row>()
        assertEquals(unset.estimate, unsetHistory[1].balanceAfter)
        assertEquals(-4000L, unsetHistory.last().balanceAfter)
        assertTrue(accountHistory(unset, rows).none { it is AccountHistoryItem.BalanceSet })
        // A set balance with nothing before it still shows where it was set.
        assertEquals(AccountHistoryItem.BalanceSet(10000, at), accountHistory(balance, rows.take(3)).last())
    }
    @Test fun cardHistoryRunsAsDebt() {
        val rows = listOf(row(1, 2000, TransactionType.TRANSFER, to = 2, time = 3000), row(2, 1000, TransactionType.EXPENSE))
        val history = accountHistory(accountBalances(listOf(card), rows).single(), rows).filterIsInstance<AccountHistoryItem.Row>()
        assertEquals(listOf(2000L to 4000L, -1000L to 6000L), history.map { it.movement to it.balanceAfter })
    }
    @Test fun adjustmentRecordsTheDifferenceInTheRightDirection() {
        val now = Instant.fromEpochMilliseconds(9000)
        val up = assertNotNull(balanceAdjustment(AccountBalance(bank, 10000), 12500, now))
        assertEquals(Triple(TransactionType.INCOME, 2500L, TransactionStatus.CONFIRMED), Triple(up.type, up.amountMinor, up.status))
        assertEquals(BALANCE_ADJUSTMENT, up.category)
        assertEquals(1L, up.accountId)
        assertEquals(12500L, accountBalances(listOf(bank), listOf(up)).single().estimate)
        val down = assertNotNull(balanceAdjustment(AccountBalance(bank, 10000), -50, now))
        assertEquals(TransactionType.EXPENSE to 10050L, down.type to down.amountMinor)
        assertEquals(-50L, accountBalances(listOf(bank), listOf(down)).single().estimate)
        // More card debt is spending; less is money in.
        val charge = assertNotNull(balanceAdjustment(AccountBalance(card, 5000), 6000, now))
        assertEquals(TransactionType.EXPENSE to 1000L, charge.type to charge.amountMinor)
        assertEquals(6000L, accountBalances(listOf(card), listOf(charge)).single().estimate)
        val paid = assertNotNull(balanceAdjustment(AccountBalance(card, 5000), 0, now))
        assertEquals(TransactionType.INCOME to 5000L, paid.type to paid.amountMinor)
        assertNull(balanceAdjustment(AccountBalance(bank, 10000), 10000, now))
        // Lands after a set balance stamped in the future, so it still moves the estimate.
        val later = bank.copy(balanceAsOf = Instant.fromEpochMilliseconds(20000))
        val stamped = assertNotNull(balanceAdjustment(AccountBalance(later, 10000), 10100, now))
        assertEquals(10100L, accountBalances(listOf(later), listOf(stamped)).single().estimate)
        assertFailsWith<IllegalArgumentException> { balanceAdjustment(AccountBalance(bank, -10), Long.MAX_VALUE, now) }
    }

    @Test fun billingDaysAndBalanceInputs() {
        assertEquals("2026-02-28", billingDate(2026, 2, 31).toString())
        assertEquals("2028-02-29", billingDate(2028, 2, 31).toString())
        assertEquals(-1234L, balanceInput("-12.34"))
        assertEquals(0L, balanceInput("0.00"))
        assertNull(balanceInput("1.001"))
    }

    @Test fun closureListsOnlyWhatStillPointsAtTheAccountAndArchivingKeepsItsBalance() {
        val at = Instant.fromEpochMilliseconds(1000)
        val card = Account(2, "[TEST] Card", AccountType.CARD, balanceMinor = 1000, linkedApps = setOf("bank.app"))
        fun row(id: Long, status: TransactionStatus, account: Long, to: Long? = null) = Transaction(id = id, title = "[TEST]", amountMinor = 500,
            type = if (to == null) TransactionType.EXPENSE else TransactionType.TRANSFER, status = status, category = "Other",
            occurredAt = at, sourceApp = null, captureId = null, accountId = account, toAccountId = to)
        val rows = listOf(row(1, TransactionStatus.NEEDS_REVIEW, 2), row(2, TransactionStatus.NEEDS_REVIEW, 9, to = 2),
            row(3, TransactionStatus.NEEDS_REVIEW, 9), row(4, TransactionStatus.CONFIRMED, 2), row(5, TransactionStatus.DUPLICATE, 2))
        val drafts = listOf(CapturedDraft(1, title = "[TEST]", amountMinor = 1, type = TransactionType.EXPENSE, inbound = false,
            occurredAt = at, sourceApp = "bank.app", accountId = 2), CapturedDraft(2, title = "[TEST]", amountMinor = 1,
            type = TransactionType.EXPENSE, inbound = false, occurredAt = at, sourceApp = "bank.app"))
        fun plan(id: Long, cardId: Long?, paidOff: Instant? = null) = DebtStatus(Debt(id, "[TEST] Plan", direction = DebtDirection.I_OWE,
            kind = DebtKind.OPEN, principalMinor = 100, totalPayableMinor = 100, paidOffAt = paidOff, createdAt = at, cardAccountId = cardId), emptyList())
        fun goal(id: Long, account: Long?, archivedAt: Instant? = null) = Goal(id, "[TEST]", 100, GoalPlan.BY_CONTRIBUTION,
            perCadenceMinor = 10, accountId = account, archivedAt = archivedAt, createdAt = at, startedOn = kotlinx.datetime.LocalDate(2026, 1, 1))
        fun rule(id: Long, account: Long?, enabled: Boolean = true) = MerchantRule(id, "[TEST]", MerchantMatch.EXACT, TransactionType.EXPENSE, 1,
            MerchantRuleSource.MANUAL, enabled = enabled, accountId = account)
        val closure = accountClosure(card, rows, drafts, listOf(plan(1, 2), plan(2, 2, paidOff = at), plan(3, 9)),
            listOf(goal(1, 2), goal(2, 2, archivedAt = at), goal(3, null)), listOf(rule(1, 2), rule(2, 2, enabled = false), rule(3, null)))
        assertEquals(AccountClosure(reviews = 3, drafts = 1, balanceMinor = 1500, cardPlans = 1, goals = 1, rules = 1, linkedApps = 1), closure)
        assertFalse(closure.clear)
        val archived = card.copy(archived = true)
        assertEquals(accountBalances(listOf(card), rows).single().estimate, accountBalances(listOf(archived), rows).single().estimate)
        assertTrue(accountClosure(Account(3, "[TEST] Empty", AccountType.WALLET), rows, drafts, emptyList(), emptyList(), emptyList()).clear)
    }

    @Test fun reviewLinkFiltersToOneAccount() {
        assertEquals(TransactionFilters(needsReview = true, accountIds = setOf(7)), ledgerLinkFilters("review:7"))
        assertEquals(TransactionFilters(), ledgerLinkFilters("review:x"))
    }
}
