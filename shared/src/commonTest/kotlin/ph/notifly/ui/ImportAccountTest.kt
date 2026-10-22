package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*

class ImportAccountTest {
    private val transaction = Transaction(title = "Imported", amountMinor = 500,
        type = TransactionType.EXPENSE, category = "Other",
        status = TransactionStatus.NEEDS_REVIEW, sourceApp = null, captureId = null,
        accountId = 0, occurredAt = Instant.fromEpochMilliseconds(0))
    private val accounts = listOf(Account(1, "Wallet", AccountType.WALLET), Account(2, "Wallet", AccountType.BANK))

    @Test fun oneAssignmentCoversOrdinaryRowsAndBothTransferRoles() {
        val expense = TransactionCsv.Entry(transaction, accountName = " Wallet ", accountType = AccountType.WALLET)
        val transfer = TransactionCsv.Entry(transaction.copy(type = TransactionType.TRANSFER),
            accountName = "wallet", accountType = AccountType.WALLET,
            toAccountName = "WALLET", toAccountType = AccountType.WALLET)
        val chosen = mapOf(importAccountKey(expense, false) to 42L)
        assertEquals(42L, chosen[importAccountKey(transfer, false)])
        assertEquals(42L, chosen[importAccountKey(transfer, true)])
        assertNull(chosen[importAccountKey(expense.copy(accountType = AccountType.BANK), false)])
        assertNull(chosen[importAccountKey(TransactionCsv.Entry(transaction.copy(sourceApp = "wallet")), false)])
    }

    @Test fun unidentifiedTransfersCanUseDifferentAccountsEvenWithTheSameApp() {
        for (pkg in listOf(null, "bank.app")) {
            val entry = TransactionCsv.Entry(transaction.copy(type = TransactionType.TRANSFER, sourceApp = pkg, fromApp = pkg, toApp = pkg))
            val chosen = mapOf(importAccountKey(entry, false) to 1L, importAccountKey(entry, true) to 2L)
            assertEquals(1L, chosen[importAccountKey(entry, false)])
            assertEquals(2L, chosen[importAccountKey(entry, true)])
            assertEquals(importAccountKey(TransactionCsv.Entry(transaction.copy(sourceApp = pkg)), false), importAccountKey(entry, false))
        }
    }
    @Test fun nameWithoutTypeRequiresExplicitAssignment() {
        val entry = TransactionCsv.Entry(transaction, accountName = "Wallet")
        assertNull(suggestedImportAccount(entry, false, accounts))
        assertNull(suggestedImportAccount(entry, false, accounts.take(1)))
    }

    @Test fun typedNamesOnlyMatchOneActiveAccountOfThatType() {
        val entry = TransactionCsv.Entry(transaction, accountName = "Wallet", accountType = AccountType.WALLET)
        assertEquals(1L, suggestedImportAccount(entry, false, accounts))
        assertNull(suggestedImportAccount(entry, false, accounts.map { it.copy(archived = true) }))
        assertNull(suggestedImportAccount(entry, false, accounts + Account(3, "Wallet", AccountType.WALLET)))
    }

    @Test fun linkedAppsStillRequireOneActiveMatch() {
        val entry = TransactionCsv.Entry(transaction.copy(sourceApp = "bank.app"))
        val linked = accounts.map { it.copy(linkedApps = setOf("bank.app")) }
        assertNull(suggestedImportAccount(entry, false, linked))
        assertEquals(1L, suggestedImportAccount(entry, false, linked.take(1)))
    }

    @Test fun ambiguousImportsDoNotFallBackToThePrimaryAccount() {
        val entry = TransactionCsv.Entry(transaction.copy(sourceApp = "bank.app"))
        val linked = accounts.mapIndexed { i, account ->
            account.copy(linkedApps = setOf("bank.app"), primaryApps = if (i == 0) setOf("bank.app") else emptySet())
        }
        assertNull(suggestedImportAccount(entry, false, linked))
        assertEquals(1L, suggestedImportAccount(entry, false, linked.take(1)))
    }
}
