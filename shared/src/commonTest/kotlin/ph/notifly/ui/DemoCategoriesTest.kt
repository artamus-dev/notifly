package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.LedgerRepository
import kotlin.test.*
import kotlin.time.Clock

class DemoCategoriesTest {
    @Test fun renameThenDeleteMovesAttachedBillsAndLegacyTransactions() = runTest {
        val transactions = DemoTransactions(emptyList())
        val bills = DemoBills()
        val ledger = DemoLedger(transactions, bills)
        val source = ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == "Bills" }
        val destination = ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == "Food" }
        val originalBills = bills.observeBills().first()
        val id = transactions.upsert(legacyTransaction("bILLS", TransactionType.EXPENSE))
        val incomeId = ledger.saveCategory(Category(name = "Bills", type = TransactionType.INCOME))
        ledger.saveCategory(Category(incomeId, "Income bills", TransactionType.INCOME))
        assertEquals(originalBills, bills.observeBills().first())
        ledger.saveCategory(source.copy(name = "Utilities"))
        assertEquals(originalBills.map { it.copy(category = "Utilities") }, bills.observeBills().first())
        assertEquals(source.id, transactions.byId(id)!!.categoryId)
        assertEquals("Utilities", transactions.byId(id)!!.category)
        assertEquals(LedgerRepository.CategoryUsage(1, originalBills.size), ledger.categoryUsage(source.id))
        ledger.deleteCategory(source.id, destination.id)
        assertEquals(originalBills.map { it.copy(category = destination.name) }, bills.observeBills().first())
        assertEquals(destination.id, transactions.byId(id)!!.categoryId)
        assertFalse(ledger.observeCategories().first().any { it.id == source.id })
    }

    @Test fun deleteCountsAndMovesLegacyNamesIgnoringCaseWithinType() = runTest {
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions, DemoBills())
        val source = ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == "Food" }
        val destination = ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == "Other" }
        val expenseId = transactions.upsert(legacyTransaction("fOOD", TransactionType.EXPENSE))
        val incomeId = transactions.upsert(legacyTransaction("fOOD", TransactionType.INCOME))
        assertEquals(LedgerRepository.CategoryUsage(1, 0), ledger.categoryUsage(source.id))
        assertFailsWith<IllegalArgumentException> { ledger.deleteCategory(source.id) }
        assertTrue(ledger.observeCategories().first().any { it.id == source.id })
        ledger.deleteCategory(source.id, destination.id)
        assertEquals(destination.id, transactions.byId(expenseId)!!.categoryId)
        assertEquals(destination.name, transactions.byId(expenseId)!!.category)
        assertNull(transactions.byId(incomeId)!!.categoryId)
        assertEquals("fOOD", transactions.byId(incomeId)!!.category)
    }

    @Test fun subCategoryRulesAndPromotionOnDelete() = runTest {
        val ledger = DemoLedger(DemoTransactions(emptyList()), DemoBills())
        val all = ledger.observeCategories().first()
        val food = all.first { it.type == TransactionType.EXPENSE && it.name == "Food" }
        val bills = all.first { it.type == TransactionType.EXPENSE && it.name == "Bills" }
        val income = all.first { it.type == TransactionType.INCOME }
        val groceries = ledger.saveCategory(Category(name = "Groceries", type = TransactionType.EXPENSE, budgetMinor = 500, parentId = food.id))
        // A sub keeps no budget of its own.
        assertNull(ledger.observeCategories().first().first { it.id == groceries }.budgetMinor)
        assertFailsWith<IllegalArgumentException> { ledger.saveCategory(Category(name = "Cafe", type = TransactionType.EXPENSE, parentId = groceries)) }
        assertFailsWith<IllegalArgumentException> { ledger.saveCategory(Category(name = "Pay", type = TransactionType.EXPENSE, parentId = income.id)) }
        assertFailsWith<IllegalArgumentException> { ledger.saveCategory(food.copy(parentId = food.id)) }
        assertFailsWith<IllegalArgumentException> { ledger.saveCategory(food.copy(parentId = bills.id)) }
        assertFailsWith<IllegalArgumentException> { ledger.saveCategory(Category(name = "Groceries", type = TransactionType.EXPENSE, parentId = bills.id)) }
        ledger.deleteCategory(food.id, null)
        assertNull(ledger.observeCategories().first().first { it.id == groceries }.parentId)
    }

    private fun legacyTransaction(category: String, type: TransactionType) = Transaction(
        title = "[TEST] Legacy category", amountMinor = 100, type = type, status = TransactionStatus.CONFIRMED,
        category = category, occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1,
    )
}
