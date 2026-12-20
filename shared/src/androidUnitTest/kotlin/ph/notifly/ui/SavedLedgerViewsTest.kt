package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.Test
import ph.notifly.data.local.SavedLedgerView
import ph.notifly.domain.model.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SavedLedgerViewsTest {
    private val today = LocalDate(2026, 3, 15)

    @Test fun presetDatesStayRelativeAndCustomRangesStayExact() {
        val filters = TransactionFilters(types = setOf(TransactionType.EXPENSE), accountIds = setOf(2L), categories = setOf("Food"),
            sourceApps = setOf(null), needsReview = true, dates = datePresets(today).first { it.key == "last30" }.range, datePreset = "last30")
        val saved = filters.toSavedView("1", "Food", " latte ", today)
        assertEquals("preset:last30", saved.date)
        assertEquals("latte", saved.query)
        assertEquals(filters, saved.toFilters(today, false))
        val later = saved.toFilters(LocalDate(2026, 4, 2), false)
        assertEquals(LocalDate(2026, 3, 4)..LocalDate(2026, 4, 2), later.dates)
        val custom = LocalDate(2026, 1, 2)..LocalDate(2026, 1, 9)
        assertEquals(custom, filters.copy(dates = custom, datePreset = null).toSavedView("2", "Jan", "", today).toFilters(LocalDate(2027, 1, 1), false).dates)
        assertEquals(true, saved.toFilters(today, true).hideRewards)
        val ambiguous = LocalDate(2026, 3, 7)
        val sevenDays = datePresets(ambiguous).first { it.key == "last7" }.range
        assertEquals(datePresets(ambiguous).first { it.key == "thisMonth" }.range, sevenDays)
        assertEquals("preset:thisMonth", filters.copy(dates = sevenDays, datePreset = "thisMonth").toSavedView("4", "Month", "", ambiguous).date)
        assertEquals("range:2026-03-01..2026-03-07", filters.copy(dates = sevenDays, datePreset = null).toSavedView("5", "Custom", "", ambiguous).date)
        val april = LocalDate(2026, 4, 2)
        assertEquals(LocalDate(2026, 4, 1)..april, filters.copy(dates = sevenDays, datePreset = "thisMonth")
            .toSavedView("6", "Month", "", ambiguous).toFilters(april, false).dates)
        assertNull(filters.copy(dates = null).toSavedView("3", "Any", "", today).toFilters(today, false).dates)
        assertFailsWith<IllegalArgumentException> { saved.copy(date = "preset:retired").toFilters(today, false) }
    }

    @Test fun reopeningAViewWithMissingChoicesKeepsThemAndSaysSo() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions(emptyList())
        val model = TransactionsModel(demo, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val messages = mutableListOf<UiEvent>()
        val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { launch { model.state.collect() }; model.events.toList(messages) }
        try {
            runCurrent()
            model.filter(TransactionFilters(accountIds = setOf(99L), categories = setOf("Gone")))
            model.search("coffee")
            runCurrent()
            model.saveView("  Old coffee ")
            runCurrent()
            val view = model.savedViews.value.single()
            assertEquals("Old coffee", view.name)
            assertEquals("coffee", view.query)
            model.saveView("old COFFEE")
            runCurrent()
            assertEquals(1, model.savedViews.value.size)
            model.filter(TransactionFilters())
            model.search("")
            runCurrent()
            assertEquals(true, model.openView(view))
            runCurrent()
            assertEquals(setOf(99L), model.state.value.filters.accountIds)
            assertEquals(setOf("Gone"), model.state.value.filters.categories)
            assertEquals("coffee", model.state.value.query)
            assertEquals("“Old coffee” opened. 2 saved choices match no transactions.", (messages.last() as UiEvent.Message).text)
            assertEquals("A saved view named “old COFFEE” already exists.", (messages[messages.size - 2] as UiEvent.Message).text)
            assertEquals(false, model.openView(view.copy(date = "preset:retired")))
            model.renameView(view.id, "Renamed")
            model.deleteView(view.id)
            runCurrent()
            assertEquals(emptyList(), model.savedViews.value)
        } finally {
            collect.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
