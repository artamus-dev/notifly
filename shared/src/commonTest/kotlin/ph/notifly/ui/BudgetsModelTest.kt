package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.domain.model.BudgetGroup
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.TransactionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BudgetsModelTest {
    @Test fun savingGroupClearsIndividualLimitAndKeepsCombinedAllocationWithinCap() = runTest {
        val ledger = DemoLedger(DemoTransactions())
        val categories = ledger.observeCategories().first { it.isNotEmpty() }.filter { it.type == TransactionType.EXPENSE }.take(2)
        ledger.saveCategory(categories[0].copy(budgetMinor = 300))
        ledger.saveCategory(categories[1].copy(budgetMinor = 400))
        ledger.saveBudgetPlan(FinancialConfiguration(900, 10_000), mapOf(categories[0].id to 300L, categories[1].id to 400L),
            listOf(BudgetGroup(name = "Essentials", fixedLimitMinor = 500, categoryIds = setOf(categories[0].id))))
        assertNull(ledger.observeCategories().first().first { it.id == categories[0].id }.budgetMinor)
        assertEquals(400L, ledger.observeCategories().first().first { it.id == categories[1].id }.budgetMinor)
        assertEquals(FinancialConfiguration(900, 10_000), ledger.observeFinancialConfiguration().first())
        assertEquals(500L, ledger.observeBudgetGroups().first().single().limit(10_000))
    }

    @Test fun invalidCombinedCapLeavesCategoriesUnchanged() = runTest {
        val ledger = DemoLedger(DemoTransactions())
        val category = ledger.observeCategories().first { it.isNotEmpty() }.first { it.type == TransactionType.EXPENSE }
        ledger.saveCategory(category.copy(budgetMinor = 700))
        assertFailsWith<IllegalArgumentException> {
            ledger.saveBudgetPlan(FinancialConfiguration(900, 10_000), mapOf(category.id to 700),
                listOf(BudgetGroup(name = "Shared", fixedLimitMinor = 300, categoryIds = emptySet())))
        }
        assertEquals(700L, ledger.observeCategories().first().first { it.id == category.id }.budgetMinor)
        assertEquals(emptyList(), ledger.observeBudgetGroups().first())
    }
}
