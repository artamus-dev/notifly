package ph.notifly.domain.model

import kotlin.test.*
import kotlin.time.Instant

class HistoryFillTest {
    private val accounts = listOf(Account(1, "[TEST] Wallet", AccountType.WALLET), Account(2, "[TEST] Bank", AccountType.BANK),
        Account(3, "[TEST] Closed", AccountType.BANK, archived = true))
    private val categories = listOf(Category(1, "Food", TransactionType.EXPENSE), Category(2, "Shopping", TransactionType.EXPENSE),
        Category(3, "Old", TransactionType.EXPENSE, archived = true), Category(4, "Salary", TransactionType.INCOME))

    private fun row(title: String = "Jollibee", account: Long = 1, category: Category = categories[0],
                    type: TransactionType = TransactionType.EXPENSE, status: TransactionStatus = TransactionStatus.CONFIRMED) =
        Transaction(title = title, amountMinor = 100, type = type, status = status, category = category.name, categoryId = category.id,
            occurredAt = Instant.fromEpochMilliseconds(0), sourceApp = null, captureId = null, accountId = account)

    private fun fill(vararg rows: Transaction, title: String = "Jollibee", type: TransactionType = TransactionType.EXPENSE) =
        historyIndex(rows.toList()).fillFor(title, type, accounts, categories)

    @Test fun takesTheMostUsedAccountAndCategory() {
        val found = fill(row(account = 2), row(account = 2), row(category = categories[1]))
        assertEquals(2L, found.accountId)
        assertEquals("Food", found.category?.name)
    }

    @Test fun aTieFillsNothing() = assertEquals(HistoryFill(), fill(row(), row(account = 2, category = categories[1])))

    @Test fun matchingIgnoresCaseAndOuterSpaces() =
        assertEquals(1L, fill(row(title = " JOLLIBEE "), title = "jollibee  ").accountId)

    @Test fun blankTitlesAndOtherTitlesMatchNothing() {
        assertEquals(HistoryFill(), fill(row(title = " "), title = " "))
        assertEquals(HistoryFill(), fill(row(), title = "Jollibe"))
    }

    @Test fun archivedAccountsAndCategoriesDoNotCount() {
        val found = fill(row(account = 3, category = categories[2]), row(account = 3, category = categories[2]), row(account = 2, category = categories[1]))
        assertEquals(2L, found.accountId)
        assertEquals("Shopping", found.category?.name)
    }

    @Test fun otherTypesAndUnconfirmedRowsAreIgnored() {
        assertEquals(HistoryFill(), fill(row(status = TransactionStatus.NEEDS_REVIEW), row(type = TransactionType.INCOME, category = categories[3])))
        assertEquals(HistoryFill(), fill(row(), type = TransactionType.TRANSFER))
    }

    @Test fun aRowWithoutACategoryIdMatchesByName() =
        assertEquals(1L, fill(row().copy(categoryId = null)).category?.id)
}
