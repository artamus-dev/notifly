package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val NOW = Instant.fromEpochMilliseconds(1_800_000_000_000)

private fun account(
    id: Long,
    name: String = "Acct $id",
    pinned: Boolean = false,
    archived: Boolean = false,
    linkedApps: Set<String> = emptySet(),
    lastFour: String? = null,
) = Account(
    id = id, name = name, type = AccountType.BANK, pinned = pinned, archived = archived,
    linkedApps = linkedApps, lastFour = lastFour,
)

private fun tx(
    accountId: Long,
    title: String = "Grab",
    sourceApp: String? = "com.maya",
    status: TransactionStatus = TransactionStatus.CONFIRMED,
    occurredAt: Instant = NOW,
    toAccountId: Long? = null,
) = Transaction(
    title = title, amountMinor = 1000, type = TransactionType.EXPENSE, status = status,
    category = "Other", occurredAt = occurredAt, sourceApp = sourceApp, captureId = null,
    accountId = accountId, toAccountId = toAccountId,
)

class AccountPickerTest {
    @Test fun pinnedAndFrequentAccountAppearsOnceInPinned() {
        val a = account(1, "Cash", pinned = true)
        val b = account(2, "Bank")
        val result = pickerSections(listOf(a, b), emptySet(), listOf(1L))
        assertEquals(listOf(PickerSection.PINNED to a, PickerSection.ALL to b), result)
    }

    @Test fun suggestedBeatsPinned() {
        val a = account(1, "Cash", pinned = true)
        val result = pickerSections(listOf(a), setOf(1L), emptyList())
        assertEquals(listOf(PickerSection.SUGGESTED to a), result)
    }

    @Test fun allSectionIsAlphabeticalCaseInsensitive() {
        val result = pickerSections(
            listOf(account(1, "bravo"), account(2, "Alpha"), account(3, "charlie")),
            emptySet(), emptyList(),
        )
        assertEquals(listOf("Alpha", "bravo", "charlie"), result.map { it.second.name })
        assertEquals(setOf(PickerSection.ALL), result.map { it.first }.toSet())
    }

    @Test fun frequentOrderIsPreserved() {
        val result = pickerSections(
            listOf(account(1, "Zed"), account(2, "Amy"), account(3, "Mid")),
            emptySet(), listOf(3L, 1L),
        )
        assertEquals(
            listOf(PickerSection.FREQUENT to 3L, PickerSection.FREQUENT to 1L, PickerSection.ALL to 2L),
            result.map { it.first to it.second.id },
        )
    }

    @Test fun frequentIgnoresReviewRowsAndOldRows() {
        val txs = listOf(
            tx(1),
            tx(2, status = TransactionStatus.NEEDS_REVIEW),
            tx(3, occurredAt = NOW - 91.days),
            tx(4, toAccountId = 5),
        )
        assertEquals(listOf(1L, 4L, 5L), frequentAccountIds(txs, NOW))
    }

    @Test fun frequentLimitsToThree() {
        val txs = (1L..5L).map { tx(it) }
        assertEquals(listOf(1L, 2L, 3L), frequentAccountIds(txs, NOW))
    }

    @Test fun frequentCountsToAccountIdOnTransfers() {
        val txs = listOf(tx(1, toAccountId = 2), tx(2))
        assertEquals(listOf(2L, 1L), frequentAccountIds(txs, NOW))
    }

    @Test fun historyGuessPicksMostUsedCaseInsensitiveTitle() {
        val accounts = listOf(account(1), account(2))
        val txs = listOf(tx(1, "Grab"), tx(1, "grab "), tx(2, "GRAB"))
        assertEquals(accounts[0], historyGuess(accounts, txs, "com.maya", "Grab"))
    }

    @Test fun historyGuessNullOnTie() {
        val accounts = listOf(account(1), account(2))
        assertNull(historyGuess(accounts, listOf(tx(1), tx(2)), "com.maya", "Grab"))
    }

    @Test fun historyGuessIgnoresArchivedAccounts() {
        val accounts = listOf(account(1), account(3, archived = true))
        val txs = listOf(tx(3), tx(3), tx(1))
        assertEquals(accounts[0], historyGuess(accounts, txs, "com.maya", "Grab"))
    }

    @Test fun historyIgnoresAccountsInAnotherCurrency() {
        val peso = account(1)
        val dollar = account(2).copy(currency = "USD")
        assertEquals(peso, historyGuess(listOf(peso, dollar), listOf(tx(1), tx(2), tx(2)), "com.maya", "Grab"))
        assertEquals(listOf(peso), historyLeaders(listOf(peso, dollar), listOf(tx(1), tx(2)), "com.maya", "Grab"))
        assertNull(historyGuess(listOf(dollar), listOf(tx(2)), "com.maya", "Grab"))
    }

    @Test fun historyGuessIgnoresOtherSourceApps() {
        val accounts = listOf(account(1), account(2))
        val txs = listOf(tx(1, sourceApp = "com.gcash"), tx(1, sourceApp = "com.gcash"), tx(1, sourceApp = "com.gcash"), tx(2))
        assertEquals(accounts[1], historyGuess(accounts, txs, "com.maya", "Grab"))
    }

    @Test fun historyGuessInboundCountsReceivingAccount() {
        val accounts = listOf(account(1), account(2))
        val txs = listOf(tx(1, toAccountId = 2), tx(1, toAccountId = 2))
        assertEquals(accounts[1], historyGuess(accounts, txs, "com.maya", "Grab", inbound = true))
        assertEquals(accounts[0], historyGuess(accounts, txs, "com.maya", "Grab"))
    }

    @Test fun historyGuessInboundNullWithoutDestination() {
        val accounts = listOf(account(1), account(2))
        assertNull(historyGuess(accounts, listOf(tx(1), tx(2)), "com.maya", "Grab", inbound = true))
    }

    @Test fun explainGuessLastFourWhenHintMatches() {
        val a = account(1, lastFour = "1234", linkedApps = setOf("com.maya"))
        assertEquals(AccountGuess.LAST_FOUR, explainGuess(a, listOf(a), "com.maya", "1234"))
    }

    @Test fun explainGuessOnlyLinkedWhenSoleLiveLinkedAccount() {
        val a = account(1, linkedApps = setOf("com.maya"))
        val archivedLinked = account(2, archived = true, linkedApps = setOf("com.maya"))
        val other = account(3, linkedApps = setOf("com.gcash"))
        assertEquals(AccountGuess.ONLY_LINKED, explainGuess(a, listOf(a, archivedLinked, other), "com.maya", null))
    }

    @Test fun explainGuessNameOtherwise() {
        val x = account(1, linkedApps = setOf("com.maya"))
        val y = account(2, linkedApps = setOf("com.maya"))
        assertEquals(AccountGuess.NAME, explainGuess(x, listOf(x, y), "com.maya", null))
    }

    @Test fun historyLeadersListsEveryTiedAccountByName() {
        val accounts = listOf(account(1, "Maya"), account(2, "BPI"), account(3, "GCash"))
        val tied = historyLeaders(accounts, listOf(tx(1), tx(2), tx(1), tx(2), tx(3)), "com.maya", "Grab")
        assertEquals(listOf(2L, 1L), tied.map { it.id })
        assertEquals("Used BPI and Maya equally. Pick one.", tieNote(tied))
        assertEquals("Used several accounts equally. Pick one.", tieNote(accounts))
        assertNull(tieNote(accounts.take(1)))
        assertNull(tieNote(emptyList()))
    }
}
