package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.*
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class MissionDetachTest {
    @Test fun attachingDetachingAndUndoingASplitLineMovesTheWholePurchase() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val now = Clock.System.now()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val rows = DemoTransactions(emptyList())
        val planner = DemoPlanner()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        })
        val model = PlannerModel(planner, rows, DemoLedger(rows), prefs)
        val events = mutableListOf<UiEvent.Message>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { if (it is UiEvent.Message) events += it } }
        try {
            val mission = planner.saveTodo(Todo(title = "[TEST] Purchases", period = TodoPeriod.DAILY, kind = TodoKind.SPEND_COUNT,
                targetCount = 3, minEachMinor = 500, accountId = 2, startedOn = day, createdAt = now))
            val id = rows.upsert(Transaction(title = "[TEST] Split", amountMinor = 500, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "", occurredAt = now, sourceApp = null, captureId = null, accountId = 1))
            val row = rows.byId(id)!!
            val ids = rows.allocate(listOf(row), listOf(SplitLine(300, "", null, "", id), SplitLine(200, "", null, "")))
            suspend fun tags() = ids.map { rows.byId(it)!!.todoId }
            model.attach(mission, ids[1]).join()
            assertEquals(listOf<Long?>(mission, mission), tags())
            model.detach(mission, ids[1]).join()
            assertEquals(listOf<Long?>(null, null), tags())
            events.last().onUndo!!()
            assertEquals(listOf<Long?>(mission, mission), tags())
        } finally { collector.cancel(); model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun detachAndUndoRespectConcurrentTagsAndTickState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val now = Clock.System.now()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val row = Transaction(id = 50, title = "[TEST] Linked", amountMinor = 500, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "", occurredAt = now, sourceApp = null, captureId = null, accountId = 1, todoId = 3)
        val rows = DemoTransactions(listOf(row))
        val planner = DemoPlanner()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        })
        val model = PlannerModel(planner, rows, DemoLedger(rows), prefs)
        val events = mutableListOf<UiEvent.Message>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { if (it is UiEvent.Message) events += it } }
        val todo = Todo(3, "[TEST] Mission", TodoPeriod.DAILY, startedOn = day, createdAt = now)
        try {
            assertTrue(todoProgress(todo, listOf(row), emptyList(), day, TimeZone.currentSystemDefault(), emptyMap()).doneByTag)
            model.detach(3, 50).join()
            assertNull(rows.byId(50)!!.todoId)
            val progress = todoProgress(todo, listOf(rows.byId(50)!!), emptyList(), day, TimeZone.currentSystemDefault(), emptyMap())
            assertFalse(progress.doneByTag)
            assertFalse(progress.done)
            assertTrue(todoProgress(todo.copy(doneFor = day), listOf(rows.byId(50)!!), emptyList(), day, TimeZone.currentSystemDefault(), emptyMap()).done)
            val undo = events.last().onUndo!!
            assertNull(events.last().undo)
            undo()
            assertEquals(3L, rows.byId(50)!!.todoId)
            rows.upsert(row.copy(todoId = 4))
            model.detach(3, 50).join()
            assertEquals("This transaction is no longer in this mission.", events.last().text)
            assertEquals(4L, rows.byId(50)!!.todoId)
            undo()
            assertEquals(4L, rows.byId(50)!!.todoId)
            rows.delete(50)
            undo()
            assertNull(rows.byId(50))
        } finally { collector.cancel(); model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }
}
