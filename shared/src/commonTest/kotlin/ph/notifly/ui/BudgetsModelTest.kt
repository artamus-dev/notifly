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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.BudgetGroup
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.Rollover
import ph.notifly.domain.model.RolloverPolicy
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.convertLimit
import ph.notifly.domain.model.periodOn
import ph.notifly.domain.model.periodsInFourYears
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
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

    private val today = LocalDate(2026, 9, 26)
    private val sep1 = LocalDate(2026, 9, 1)
    private val aug1 = LocalDate(2026, 8, 1)
    private val weekly = BudgetPeriod(BudgetCadence.WEEKLY, LocalDate(2026, 9, 21))

    private fun spend(day: String, amountMinor: Long, category: String = "Food") = Transaction(
        title = "[TEST] $category", amountMinor = amountMinor, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
        category = category, occurredAt = LocalDate.parse(day).atTime(LocalTime(12, 0)).toInstant(TimeZone.UTC),
        sourceApp = null, captureId = null, accountId = 1)

    private fun cat(id: Long, name: String, limit: Long?, rollover: Rollover = Rollover()) =
        Category(id = id, name = name, type = TransactionType.EXPENSE, budgetMinor = limit, rollover = rollover)

    private fun progress(config: FinancialConfiguration, cats: List<Category>, groups: List<BudgetGroup> = emptyList(), rows: List<Transaction> = emptyList()) =
        budgetProgress(rows, cats, groups, config, null, today, TimeZone.UTC)

    private fun save(
        config: FinancialConfiguration, cats: List<Category>, oldGroups: List<BudgetGroup> = emptyList(), rows: List<Transaction> = emptyList(),
        monthly: Long? = config.monthlyCapMinor, budgets: Map<Long, Long?> = emptyMap(), groups: List<BudgetGroup> = oldGroups,
        capPolicy: RolloverPolicy? = null, policies: Map<Long, RolloverPolicy> = emptyMap(),
    ) = planBudgetSave(config, cats, oldGroups, progress(config, cats, oldGroups, rows), monthly, config.plannedIncomeMinor, budgets, groups, capPolicy, policies)

    @Test fun planSaveUnchangedLimitAndPolicyKeepsStoredRollover() {
        val stored = Rollover(RolloverPolicy.SURPLUS, aug1, 0)
        val cats = listOf(cat(1, "Food", 1_000, stored))
        val group = BudgetGroup(id = 10, name = "G", fixedLimitMinor = 9_000, categoryIds = setOf(1), rollover = stored)
        val plan = save(FinancialConfiguration(), cats, listOf(group))
        assertEquals(emptyMap(), plan.rollovers)
        assertEquals(stored, plan.groups.single().rollover)
    }

    @Test fun planSaveChangedCategoryLimitFreezesSurplusCarry() {
        val cats = listOf(cat(1, "Food", 1_000, Rollover(RolloverPolicy.SURPLUS, aug1, 0)))
        val config = FinancialConfiguration()
        val carry = progress(config, cats).categories.getValue(1).carryMinor
        assertEquals(1_000L, carry)
        val plan = save(config, cats, budgets = mapOf(1L to 2_000L))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, carry), plan.rollovers.getValue(1))
    }

    @Test fun planSaveTurningPolicyOnStartsAtCurrentPeriodWithZeroCarry() {
        val cats = listOf(cat(1, "Food", 1_000))
        val plan = save(FinancialConfiguration(), cats, policies = mapOf(1L to RolloverPolicy.SURPLUS))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, 0), plan.rollovers.getValue(1))
    }

    @Test fun planSaveSwitchingFromBothClampsNegativeCarryOrResets() {
        val cats = listOf(cat(1, "Food", 1_000, Rollover(RolloverPolicy.BOTH, aug1, 0)))
        val config = FinancialConfiguration()
        val rows = listOf(spend("2026-08-10", 3_000))
        assertEquals(-2_000L, progress(config, cats, rows = rows).categories.getValue(1).carryMinor)
        val surplus = save(config, cats, rows = rows, policies = mapOf(1L to RolloverPolicy.SURPLUS))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, 0), surplus.rollovers.getValue(1))
        val reset = save(config, cats, rows = rows, policies = mapOf(1L to RolloverPolicy.RESET))
        assertEquals(Rollover(), reset.rollovers.getValue(1))
    }

    @Test fun planSaveFreezesGroupCarryOnMemberChangeAndStartsNewGroupAtZero() {
        val cats = listOf(cat(1, "Food", null), cat(3, "Transport", null))
        val surplus = Rollover(RolloverPolicy.SURPLUS, aug1, 0)
        val old = BudgetGroup(id = 10, name = "G", fixedLimitMinor = 9_000, categoryIds = setOf(1), rollover = surplus)
        val config = FinancialConfiguration()
        assertEquals(9_000L, progress(config, cats, listOf(old)).groups.getValue(10).carryMinor)
        val edited = old.copy(categoryIds = setOf(1, 3))
        val added = BudgetGroup(name = "New", fixedLimitMinor = 500, categoryIds = setOf(3), rollover = Rollover(RolloverPolicy.SURPLUS))
        val plan = save(config, cats, listOf(old), groups = listOf(edited, added))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, 9_000), plan.groups[0].rollover)
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, 0), plan.groups[1].rollover)
    }

    @Test fun planSaveCapLimitChangeFreezesCarryAndClearingCapKeepsNoCap() {
        val config = FinancialConfiguration(monthlyCapMinor = 5_000, capRollover = Rollover(RolloverPolicy.SURPLUS, aug1, 0))
        assertEquals(5_000L, progress(config, emptyList()).cap!!.carryMinor)
        val changed = save(config, emptyList(), monthly = 6_000)
        assertEquals(6_000L, changed.config.monthlyCapMinor)
        assertEquals(Rollover(RolloverPolicy.SURPLUS, sep1, 5_000), changed.config.capRollover)
        val cleared = save(config, emptyList(), monthly = null)
        assertNull(cleared.config.monthlyCapMinor)
    }

    private fun periodPlan(
        config: FinancialConfiguration, cats: List<Category>, groups: List<BudgetGroup> = emptyList(), convert: Boolean, startFresh: Boolean = false,
    ) = planPeriodChange(config, cats, groups, { cut -> budgetProgress(emptyList(), cats, groups, config, null, today, TimeZone.UTC, cut) }, config.period.schedule(null), weekly, null, today, convert, startFresh)

    @Test fun periodChangeConvertsCapIncomeAndFixedLimitsButKeepsPercentages() {
        val config = FinancialConfiguration(monthlyCapMinor = 100_000, plannedIncomeMinor = 200_000)
        val cats = listOf(cat(1, "Food", 10_000), cat(3, "Transport", 2_000))
        val fixed = BudgetGroup(id = 10, name = "Fixed", fixedLimitMinor = 30_000, categoryIds = setOf(3))
        val percent = BudgetGroup(id = 11, name = "Percent", incomeBasisPoints = 2_000)
        val from = config.period.schedule(null).periodsInFourYears()
        val to = weekly.schedule(null).periodsInFourYears()
        val plan = periodPlan(config, cats, listOf(fixed, percent), convert = true)
        assertEquals(weekly, plan.config.period)
        assertEquals(weekly.schedule(null).periodOn(today), plan.current)
        assertEquals(convertLimit(100_000, from, to), plan.config.monthlyCapMinor)
        assertEquals(convertLimit(200_000, from, to), plan.config.plannedIncomeMinor)
        assertEquals(mapOf(1L to convertLimit(10_000, from, to), 3L to convertLimit(2_000, from, to)), plan.budgets)
        assertEquals(convertLimit(30_000, from, to), plan.groups[0].fixedLimitMinor)
        assertEquals(2_000, plan.groups[1].incomeBasisPoints)
        assertNull(plan.groups[1].fixedLimitMinor)
    }

    @Test fun periodChangeWithoutConvertKeepsLimitsAndRestartsCarryAtNewPeriod() {
        val surplus = Rollover(RolloverPolicy.SURPLUS, aug1, 0)
        val config = FinancialConfiguration(monthlyCapMinor = 7_000, capRollover = Rollover(RolloverPolicy.BOTH, aug1, 0))
        val cats = listOf(cat(1, "Food", 1_000, surplus), cat(3, "Transport", 2_000))
        val group = BudgetGroup(id = 10, name = "G", fixedLimitMinor = 4_000, categoryIds = emptySet(), rollover = surplus)
        val newStart = weekly.schedule(null).periodOn(today).start
        val kept = periodPlan(config, cats, listOf(group), convert = false)
        assertEquals(7_000L, kept.config.monthlyCapMinor)
        assertEquals(mapOf(1L to 1_000L, 3L to 2_000L), kept.budgets)
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 1_000), kept.rollovers.getValue(1))
        assertEquals(Rollover(), kept.rollovers.getValue(3))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 4_000), kept.groups.single().rollover)
        assertEquals(Rollover(RolloverPolicy.BOTH, newStart, 7_000), kept.config.capRollover)
        val fresh = periodPlan(config, cats, listOf(group), convert = false, startFresh = true)
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 0), fresh.rollovers.getValue(1))
        assertEquals(Rollover(), fresh.rollovers.getValue(3))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 0), fresh.groups.single().rollover)
        assertEquals(Rollover(RolloverPolicy.BOTH, newStart, 0), fresh.config.capRollover)
    }

    @Test fun periodChangeFreezesOnlyOldPeriodsEndedByTheNewStart() {
        // Weekly to monthly on Sep 26: spending in the Sep weeks belongs to the new September period, not to carry-over.
        val config = FinancialConfiguration(monthlyCapMinor = 1_000, period = weekly,
            capRollover = Rollover(RolloverPolicy.SURPLUS, LocalDate(2026, 8, 3), 0))
        val rows = listOf(spend("2026-09-08", 500))
        val plan = planPeriodChange(config, emptyList(), emptyList(),
            { cut -> budgetProgress(rows, emptyList(), emptyList(), config, null, today, TimeZone.UTC, cut) },
            weekly.schedule(null), BudgetPeriod(), null, today, convert = false, startFresh = false)
        assertEquals(Rollover(RolloverPolicy.SURPLUS, LocalDate(2026, 9, 1), 4_000), plan.config.capRollover)
    }

    @Test fun budgetsAlreadyFrozenAtTheNewStartAreLeftAlone() {
        val nov15 = LocalDate(2026, 11, 15)
        val frozen = FinancialConfiguration(monthlyCapMinor = 1_000, capRollover = Rollover(RolloverPolicy.SURPLUS, nov15, 700))
        assertTrue(budgetsFrozenAt(nov15, frozen, listOf(cat(1, "Food", 500)), emptyList()))
        assertFalse(budgetsFrozenAt(LocalDate(2026, 11, 1), frozen, emptyList(), emptyList()))
        assertFalse(budgetsFrozenAt(nov15, frozen, listOf(cat(2, "Fuel", 500, Rollover(RolloverPolicy.BOTH, aug1, 0))), emptyList()))
    }

    @Test fun periodChangeRaisesCapSoRoundedAllocationsStillFit() {
        val from = FinancialConfiguration().period.schedule(null).periodsInFourYears()
        val to = weekly.schedule(null).periodsInFourYears()
        val limit = assertNotNull((1L..1_000L).firstOrNull { 10 * convertLimit(it, from, to) > convertLimit(10 * it, from, to) })
        val cats = (1L..10L).map { cat(it, "C$it", limit) }
        val plan = periodPlan(FinancialConfiguration(monthlyCapMinor = 10 * limit), cats, convert = true)
        val allocated = plan.budgets.values.sumOf { it!! }
        assertTrue(convertLimit(10 * limit, from, to) < allocated)
        assertTrue(plan.config.monthlyCapMinor!! >= allocated)
    }

    @Test fun periodChangeRowsListCapCategoriesAndGroupsWithOldAndNewLimits() {
        val config = FinancialConfiguration(monthlyCapMinor = 100_000)
        val cats = listOf(cat(1, "Food", 10_000))
        val group = BudgetGroup(id = 10, name = "Essentials", fixedLimitMinor = 30_000, categoryIds = emptySet())
        val from = config.period.schedule(null).periodsInFourYears()
        val to = weekly.schedule(null).periodsInFourYears()
        val rows = periodPlan(config, cats, listOf(group), convert = true).rows
        assertEquals(listOf("Overall cap", "Food", "Essentials"), rows.map { it.name })
        assertEquals(listOf(100_000L, 10_000L, 30_000L), rows.map { it.oldLimitMinor })
        assertEquals(listOf(100_000L, 10_000L, 30_000L).map { convertLimit(it, from, to) }, rows.map { it.newLimitMinor })
    }
}
