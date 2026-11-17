package ph.notifly.ui

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.CardStatement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DemoCardStatementsTest {
    private val closing = LocalDate(2026, 1, 1)
    private val today = LocalDate(2026, 6, 1)

    private suspend fun setup(): Triple<DemoLedger, DemoCardStatements, Long> {
        val statements = DemoCardStatements()
        val ledger = DemoLedger(DemoTransactions(emptyList()), statements = statements)
        val other = ledger.saveAccount(Account(name = "[TEST] Other card", type = AccountType.CARD))
        statements.save(CardStatement(cardAccountId = other, closingOn = closing, closingBalanceMinor = 50_000,
            minimumDueMinor = 5_000, dueOn = LocalDate(2026, 1, 20)), today)
        return Triple(ledger, statements, other)
    }

    @Test fun deletingCardClearsItsStatementsOnly() = runTest {
        val (ledger, statements, other) = setup()
        assertEquals(true, statements.hasStatements(3))
        ledger.deleteAccount(3)
        assertEquals(false, statements.hasStatements(3))
        assertEquals(listOf(other), statements.observeStatements().value.map { it.cardAccountId })
    }

    @Test fun changingCardWithStatementsRefusesUntilStatementsDeleted() = runTest {
        val (ledger, statements, other) = setup()
        val card = ledger.observeAccounts().value.first { it.id == other }
        val bank = card.copy(type = AccountType.BANK)
        val error = assertFailsWith<IllegalArgumentException> { ledger.saveAccount(bank) }
        assertEquals("Statements are saved for this card. Delete them before changing its type.", error.message)
        assertEquals(true, statements.hasStatements(other))
        statements.deleteForCard(other)
        ledger.saveAccount(bank)
        assertEquals(AccountType.BANK, ledger.observeAccounts().value.first { it.id == other }.type)
    }
}
