package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import ph.notifly.domain.model.BudgetGroup
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.TransactionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsModelTest {
    @Test fun demoGroupIdsStayUniqueWhenRemovingAndAddingGroups() = runTest {
        val ledger = DemoLedger(DemoTransactions())
        val config = FinancialConfiguration()
        ledger.saveBudgetPlan(config, emptyMap(), listOf(
            BudgetGroup(name = "First", fixedLimitMinor = 100),
            BudgetGroup(name = "Retained", fixedLimitMinor = 100)))
        val original = ledger.observeBudgetGroups().first()
        val retained = original.last()
        ledger.saveBudgetPlan(config, emptyMap(), listOf(retained,
            BudgetGroup(name = "New", fixedLimitMinor = 100),
            BudgetGroup(name = "Another new", fixedLimitMinor = 100)))
        val saved = ledger.observeBudgetGroups().first()
        assertEquals(retained, saved.first())
        assertEquals(saved.size, saved.map { it.id }.distinct().size)
        assertTrue(saved.drop(1).all { it.id > original.maxOf { group -> group.id } })
        ledger.saveBudgetPlan(config, emptyMap(), listOf(BudgetGroup(name = "New first", fixedLimitMinor = 100), retained))
        val reordered = ledger.observeBudgetGroups().first()
        assertEquals(retained, reordered.last())
        assertTrue(reordered.first().id > saved.maxOf { it.id })
    }

    @Test fun savingTwiceKeepsGroupsEvenWhenSavedGroupsDoNotChange() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions())
        val model = BudgetsModel(ledger)
        try {
            val category = ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE }
            val group = BudgetGroup(name = "Shared", fixedLimitMinor = 500, categoryIds = setOf(category.id))
            model.loadGroups(emptyList())
            model.addGroup()
            model.save(1_000, 10_000, emptyMap(), listOf(group)).join()
            val saved = ledger.observeBudgetGroups().first()
            assertEquals(saved.single().id, model.groupDrafts!!.single().id)
            model.save(1_000, 20_000, emptyMap(), saved).join()
            assertEquals(saved.single().id, model.groupDrafts!!.single().id)
            val drafts = model.groupDrafts!!.map { BudgetGroup(it.id, it.name, 500, null, it.categoryIds) }
            model.save(1_000, 20_000, emptyMap(), drafts).join()
            assertEquals(saved, ledger.observeBudgetGroups().first())
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun removingThenAddingGroupsNeverReusesAnotherDraftIdOrReordersEdits() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = BudgetsModel(DemoLedger(DemoTransactions()))
        try {
            model.loadGroups(emptyList())
            model.addGroup(); model.addGroup()
            model.removeGroup(model.groupDrafts!!.first().id)
            model.addGroup()
            val before = model.groupDrafts!!
            assertEquals(2, before.map { it.id }.distinct().size)
            model.updateGroup(before.first().copy(name = "Edited"))
            assertEquals(before.map { it.id }, model.groupDrafts!!.map { it.id })
            assertEquals("Edited", model.groupDrafts!!.first().name)
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun percentageParsingRejectsOverflowAndInvalidBoundaries() {
        assertEquals(1, "0.01".toBasisPoints())
        assertEquals(10_000, "100.00".toBasisPoints())
        assertEquals(3_525, "35,25".toBasisPoints())
        listOf("42949673", "2147483648", "0", "100.01", "101", "1.234", "-1", "").forEach {
            assertFailsWith<IllegalArgumentException>(it) { it.toBasisPoints() }
        }
    }

    @Test fun insightsKeepsSameNamedGroupsAndHandlesRoundedZeroLimits() {
        val groups = listOf(
            BudgetGroup(id = 1, name = "Shared", incomeBasisPoints = 1, categoryIds = setOf(1)),
            BudgetGroup(id = 2, name = "Shared", fixedLimitMinor = 5, categoryIds = setOf(2)))
        val insights = groupBudgetInsights(groups, emptyList(), 1)
        assertEquals(listOf(1L, 2L), insights.map { it.id })
        assertEquals(listOf(0L, 5L), insights.map { it.limit })
        assertEquals(0L, budgetUtilizationOrder(0, 0))
        assertEquals(Long.MAX_VALUE, budgetUtilizationOrder(1, 0))
        assertTrue(budgetUtilizationOrder(1, 0) > budgetUtilizationOrder(1, 5))
    }

    @Test fun categoriesSharingAWindowGetDistinctHuesIndependentOfOrdering() {
        val expense = listOf("Food", "Transport", "Bills", "Shopping", "Other")
        val income = listOf("Salary", "Business", "Interest", "Refunds", "Gifts", "Other")
        listOf(expense, income).forEach { names ->
            val slots = categoryColorSlots(listOf(names), 16)
            assertEquals(names.size, slots.values.distinct().size)
            assertEquals(slots, categoryColorSlots(listOf(names.reversed()), 16))
        }
        val windows = listOf(expense, income, listOf("Food", "Gifts", "Rent"))
        val slots = categoryColorSlots(windows, 16)
        windows.forEach { window -> assertEquals(window.size, window.map { slots.getValue(it) }.distinct().size) }
        assertEquals(slots, categoryColorSlots(windows.reversed(), 16))
        val sixteen = (1..16).map { "Category $it" }
        assertEquals(16, categoryColorSlots(listOf(sixteen), 16).values.distinct().size)
    }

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
