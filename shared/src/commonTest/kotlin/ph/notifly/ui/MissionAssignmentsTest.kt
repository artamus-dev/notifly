package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class MissionAssignmentsTest {
    private val zone = TimeZone.currentSystemDefault()
    private val now = Clock.System.now()
    private val today = now.toLocalDateTime(zone).date

    private fun row(id: Long, type: TransactionType = TransactionType.EXPENSE, todoId: Long? = null,
                    status: TransactionStatus = TransactionStatus.CONFIRMED, daysAgo: Int = 0) =
        Transaction(id, "[TEST] row $id", 1_000, type = type, status = status, category = "",
            occurredAt = if (daysAgo == 0) now else today.minus(daysAgo, DateTimeUnit.DAY).atStartOfDayIn(zone),
            sourceApp = null, captureId = null, accountId = 1, toAccountId = 2L.takeIf { type == TransactionType.TRANSFER }, todoId = todoId)

    private suspend fun fixture(): Pair<DemoTransactions, DemoPlanner> {
        val transactions = DemoTransactions(listOf(
            row(10), row(11, TransactionType.TRANSFER), row(12, status = TransactionStatus.NEEDS_REVIEW),
            row(13, TransactionType.INCOME), row(14, todoId = 77), row(15, daysAgo = 3)))
        val planner = DemoPlanner()
        planner.saveTodo(Todo(77, "[TEST] Other", TodoPeriod.DAILY, startedOn = today, createdAt = now))
        planner.saveTodo(Todo(78, "[TEST] Daily", TodoPeriod.DAILY, startedOn = today, createdAt = now))
        return transactions to planner
    }

    @Test fun bulkAssignTagsOnlyEligibleRowsAndNeverStealsAnotherMissionsTag() = runTest {
        val (transactions, planner) = fixture()
        val result = assignToMission(transactions, planner, 78, listOf(10, 11, 12, 13, 14, 15), today, zone)

        assertEquals(listOf(10L, 11L, 12L), result.assigned)
        assertEquals(3, result.skipped)
        assertEquals("3 transactions assigned to [TEST] Daily; 3 not eligible", result.message())
        assertEquals(listOf<Long?>(78, 78, 78, null, 77, null), (10L..15L).map { transactions.byId(it)!!.todoId })
    }

    @Test fun singleAssignFailsWithAMessageWhenTheRowCannotJoin() = runTest {
        val (transactions, planner) = fixture()
        val error = assertFailsWith<IllegalArgumentException> { assignToMission(transactions, planner, 78, listOf(13), today, zone) }
        assertEquals("This transaction can't join this mission. Only untagged expenses and transfers in its period qualify.", error.message)
        assertNull(transactions.byId(13)!!.todoId)
        assertFailsWith<IllegalArgumentException> { assignToMission(transactions, planner, 999, listOf(10), today, zone) }
    }

    @Test fun endedMissionsTakeNoNewTransactions() = runTest {
        val (transactions, planner) = fixture()
        planner.saveTodo(Todo(79, "[TEST] One-off", TodoPeriod.DAILY, repeats = false, startedOn = today.minus(2, DateTimeUnit.DAY), createdAt = now))
        val error = assertFailsWith<IllegalArgumentException> { assignToMission(transactions, planner, 79, listOf(15), today, zone) }
        assertEquals("This mission has ended. Choose a current mission.", error.message)
    }

    @Test fun unassignRemovesOnlyMatchingTagsAndUndoRestoresThem() = runTest {
        val (transactions, planner) = fixture()
        assignToMission(transactions, planner, 78, listOf(10, 11), today, zone)

        // Scoped to one mission, another mission's tag stays.
        val previous = unassignFromMission(transactions, listOf(10, 11, 14), missionId = 78)
        assertEquals(listOf(10L, 11L), previous.map { it.id })
        assertEquals(listOf<Long?>(null, null, 77), listOf(10L, 11L, 14L).map { transactions.byId(it)!!.todoId })

        // Undo skips a row tagged elsewhere since.
        transactions.upsert(transactions.byId(11)!!.copy(todoId = 77))
        restoreMissionTags(transactions, previous)
        assertEquals(78, transactions.byId(10)!!.todoId)
        assertEquals(77, transactions.byId(11)!!.todoId)

        val single = assertFailsWith<IllegalArgumentException> { unassignFromMission(transactions, listOf(13)) }
        assertEquals("This transaction isn't assigned to a mission.", single.message)
    }

    @Test fun transactionsScreenAssignsAndUnassignsTheSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (transactions, planner) = fixture()
        val model = TransactionsModel(transactions, DemoLedger(transactions), planner = planner)
        val events = mutableListOf<UiEvent>()
        val collector = launch { model.events.collect { events += it } }
        try {
            var cleared = 0
            model.assignMission(listOf(10L, 11L, 13L).map { transactions.byId(it)!! }, 78) { cleared++ }
            runCurrent()
            assertEquals(1, cleared)
            assertEquals("2 transactions assigned to [TEST] Daily; 1 not eligible", (events.last() as UiEvent.Message).text)

            model.unassignMission(listOf(10L, 14L).map { transactions.byId(it)!! }) { cleared++ }
            runCurrent()
            assertEquals(2, cleared)
            val message = events.last() as UiEvent.Message
            assertEquals("2 transactions unassigned from missions", message.text)
            assertNull(transactions.byId(10)!!.todoId)
            assertNull(transactions.byId(14)!!.todoId)
            assertEquals(78, transactions.byId(11)!!.todoId)
            message.onUndo!!()
            assertEquals(78, transactions.byId(10)!!.todoId)
            assertEquals(77, transactions.byId(14)!!.todoId)
        } finally { collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
}
