package ph.notifly.ui

import android.os.Bundle
import android.os.Parcel
import androidx.compose.runtime.snapshots.Snapshot
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.TransactionType
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SavedDraftRestoreTest {
    /** What the framework does at process death: serialize the handle's state, then rebuild a handle from the bytes. */
    private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle {
        val bundle = savedStateProvider().saveState()
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            return SavedStateHandle.createHandle(parcel.readBundle(Bundle::class.java.classLoader), null)
        } finally { parcel.recycle() }
    }

    @Test fun missionAndNoteFormsKnowTheirUnsavedEditsBeforeAndAfterProcessDeath() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val planner = DemoPlanner()
        val todo = planner.observeTodos().first().first()
        val note = planner.observeNotes().first().first()
        val handle = SavedStateHandle()
        val mission = TodoEditorModel(planner, DemoLedger(DemoTransactions()), todo.id, savedState = handle)
        val editor = NoteEditorModel(planner, note.id, handle)
        val models = mutableListOf<ScreenModel>(mission, editor)
        try {
            runCurrent()
            assertFalse(mission.state.value.dirty)
            assertFalse(editor.state.value.dirty)
            mission.edit { copy(title = "[TEST] mission") }
            editor.edit { copy(body = "[TEST] note") }
            runCurrent()
            assertTrue(mission.state.value.dirty)
            assertTrue(editor.state.value.dirty)

            val saved = handle.afterProcessDeath()
            val restoredMission = TodoEditorModel(planner, DemoLedger(DemoTransactions()), todo.id, savedState = saved).also { models += it }
            val restoredNote = NoteEditorModel(planner, note.id, saved).also { models += it }
            runCurrent()
            assertTrue(restoredMission.state.value.dirty)
            assertTrue(restoredNote.state.value.dirty)
            restoredMission.edit { copy(title = todo.title) }
            restoredNote.edit { copy(body = note.body) }
            assertFalse(restoredMission.state.value.dirty)
            assertFalse(restoredNote.state.value.dirty)
        } finally { models.forEach { it.viewModelScope.cancel() }; runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun anUnsavedTransactionFormComesBackAfterProcessDeathWithTheSameDirtyBaseline() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val handle = SavedStateHandle()
        val editor = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = handle,
            computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            val loadedDate = editor.state.value.date
            val loadedTime = editor.state.value.time
            assertTrue(editor.state.value.loaded)
            assertFalse(editor.state.value.dirty)
            assertFalse(handle.contains("editor-draft"), "an untouched form leaves nothing behind")

            // Changing the date resets the time, so the time is set as its own edit.
            editor.edit(date = "2026-03-04")
            editor.edit(title = "[TEST] lunch", amount = "123.45", type = TransactionType.EXPENSE, accountId = 1, time = "12:30")
            runCurrent()
            assertTrue(editor.state.value.dirty)

            val restoredHandle = handle.afterProcessDeath()
            val restored = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = restoredHandle,
                computeDispatcher = StandardTestDispatcher(testScheduler))
            try {
                runCurrent()
                val s = restored.state.value
                assertEquals("[TEST] lunch", s.title)
                assertEquals("123.45", s.amount)
                assertEquals(1L, s.accountId)
                assertEquals("2026-03-04", s.date)
                assertEquals("12:30", s.time)
                assertTrue(s.dirty, "the restored form is still unsaved work")
                assertTrue(s.loaded)
                // Nothing was written to the ledger to make that happen.
                assertTrue(transactions.observeAll().first().none { it.title == "[TEST] lunch" })
                // Reverting every field to what was loaded makes it clean again, so the discard prompt stays honest.
                restored.edit(date = loadedDate)
                restored.edit(title = "", amount = "", accountId = null, time = loadedTime)
                assertFalse(restored.state.value.dirty)
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })

    @Test fun anExplicitTransactionCategoryChoiceSurvivesProcessDeathAndCountsOnce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        val prefs = preferences()
        fun editor(handle: SavedStateHandle) = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), savedState = handle,
            categoryPreferences = prefs, computeDispatcher = StandardTestDispatcher(testScheduler))
        val models = mutableListOf<EditorModel>()
        try {
            val handle = SavedStateHandle()
            val chooser = editor(handle).also { models += it }
            runCurrent()
            val choice = chooser.state.value.categories.first { it.type == TransactionType.EXPENSE && it.name != chooser.state.value.category }
            chooser.edit(title = "[TEST] chosen", amount = "10.00", accountId = 1)
            chooser.chooseCategory(choice.name)
            runCurrent()
            val restoredHandle = handle.afterProcessDeath()
            val restored = editor(restoredHandle).also { models += it }
            runCurrent()
            assertEquals(choice.name, restored.state.value.category)
            restored.save()
            runCurrent()
            assertEquals(mapOf(choice.id to 1L), prefs.categoryChoices.first())
            assertFalse(restoredHandle.afterProcessDeath().contains("editor-draft"), "a committed save clears the draft and its choice")

            // Untouched category and an older draft whose category differs but carries no choice both leave history alone.
            val untouched = SavedStateHandle()
            val untouchedSource = editor(untouched).also { models += it }
            runCurrent()
            untouchedSource.edit(title = "[TEST] untouched", amount = "11.00", accountId = 1)
            runCurrent()
            val older = SavedStateHandle()
            val olderSource = editor(older).also { models += it }
            runCurrent()
            olderSource.edit(title = "[TEST] older", amount = "12.00", accountId = 1, category = choice.name)
            runCurrent()
            val legacy = older.loadEditorDraft("editor-draft")!!
            assertNull(legacy.explicitCategory)
            older.storeEditorDraft("editor-draft", legacy)
            for (h in listOf(untouched, older)) {
                editor(h.afterProcessDeath()).also { models += it }.let { runCurrent(); it.save(); runCurrent() }
            }
            assertEquals(3, transactions.observeAll().first().count { it.title.startsWith("[TEST] ") })
            assertEquals(mapOf(choice.id to 1L), prefs.categoryChoices.first())
        } finally { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    }

    @Test fun aStatementBillScheduleSurvivesProcessDeathAndCannotRescheduleIntoHistory() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val bills = DemoBills()
        val ledger = DemoLedger(transactions, bills)
        val models = mutableListOf<BillEditorModel>()
        val jan5 = kotlinx.datetime.LocalDate.parse("2026-01-05")
        try {
            val handle = SavedStateHandle()
            val source = BillEditorModel(bills, ledger, 0, savedState = handle).also { models += it }
            runCurrent()
            source.edit(name = "[TEST] statement bill", amount = "850.00", due = kotlinx.datetime.LocalDate.parse("2026-03-10"),
                repeat = ph.notifly.domain.model.BillRepeat.STATEMENT, statementDay = "25", daysAfter = "21", windowDays = "5")
            runCurrent()
            val restored = BillEditorModel(bills, ledger, 0, savedState = handle.afterProcessDeath()).also { models += it }
            runCurrent()
            assertEquals(Triple("25", "21", "5"), restored.state.value.let { Triple(it.statementDay, it.daysAfter, it.windowDays) })
            restored.save()
            runCurrent()
            val saved = bills.observeBills().first().single { it.name == "[TEST] statement bill" }
            // The Feb 25 statement falls due Mar 18, the first due date on or after the chosen Mar 10.
            assertEquals(kotlinx.datetime.LocalDate.parse("2026-03-18"), saved.startsOn)
            assertEquals(Triple(25, 21, 5), Triple(saved.statementDay, saved.daysAfterStatement, saved.windowDays))

            val paidId = bills.save(ph.notifly.domain.model.Bill(name = "[TEST] paid bill", amountMinor = 100, startsOn = jan5,
                repeat = ph.notifly.domain.model.BillRepeat.MONTHLY, status = ph.notifly.domain.model.TransactionStatus.CONFIRMED,
                createdAt = kotlin.time.Instant.fromEpochMilliseconds(0)))
            bills.settle(paidId, jan5, null)
            val editor = BillEditorModel(bills, ledger, paidId).also { models += it }
            runCurrent()
            assertEquals(jan5, editor.state.value.lastRecorded)
            editor.edit(due = jan5, repeat = ph.notifly.domain.model.BillRepeat.BIWEEKLY)
            editor.save()
            runCurrent()
            assertEquals("Start the new schedule after the last recorded payment on Jan 5, 2026.", editor.state.value.scheduleError)
            assertEquals(ph.notifly.domain.model.BillRepeat.MONTHLY, bills.byId(paidId)!!.repeat)
        } finally { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    }

    @Test fun aBillFormIsDirtyOnlyWhileItDiffersFromTheStoredBill() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val bills = DemoBills()
        val ledger = DemoLedger(transactions, bills)
        val models = mutableListOf<BillEditorModel>()
        try {
            val id = bills.save(ph.notifly.domain.model.Bill(name = "[TEST] stored bill", amountMinor = 85000,
                startsOn = kotlinx.datetime.LocalDate.parse("2026-03-10"), repeat = ph.notifly.domain.model.BillRepeat.MONTHLY,
                status = ph.notifly.domain.model.TransactionStatus.NEEDS_REVIEW, createdAt = kotlin.time.Instant.fromEpochMilliseconds(0)))
            val handle = SavedStateHandle()
            val detected = BillEditorModel(bills, ledger, id, savedState = handle).also { models += it }
            val prefilled = BillEditorModel(bills, ledger, 0, kotlinx.datetime.LocalDate.parse("2026-04-01")).also { models += it }
            runCurrent()
            assertFalse(prefilled.state.value.dirty)
            assertFalse(detected.state.value.dirty)
            detected.edit(amount = "900.00")
            assertTrue(detected.state.value.dirty)
            runCurrent()
            val restored = BillEditorModel(bills, ledger, id, savedState = handle.afterProcessDeath()).also { models += it }
            runCurrent()
            assertTrue(restored.state.value.dirty)
            restored.edit(amount = "850.00")
            assertFalse(restored.state.value.dirty)
        } finally { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    }

    @Test fun anExplicitBillCategoryChoiceSurvivesProcessDeathAndCountsOnce() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val bills = DemoBills()
        val ledger = DemoLedger(transactions, bills)
        val prefs = preferences()
        fun editor(handle: SavedStateHandle) = BillEditorModel(bills, ledger, 0, savedState = handle, categoryPreferences = prefs)
        val models = mutableListOf<BillEditorModel>()
        try {
            val handle = SavedStateHandle()
            val chooser = editor(handle).also { models += it }
            runCurrent()
            val choice = chooser.state.value.categories.first { it != chooser.state.value.category }
            val choiceId = chooser.state.value.categoryIds.getValue(choice)
            chooser.edit(name = "[TEST] chosen bill", amount = "10.00")
            chooser.chooseCategory(choice)
            runCurrent()
            val restoredHandle = handle.afterProcessDeath()
            val restored = editor(restoredHandle).also { models += it }
            runCurrent()
            assertEquals(choice, restored.state.value.category)
            restored.save()
            runCurrent()
            assertEquals(mapOf(choiceId to 1L), prefs.categoryChoices.first())
            assertFalse(restoredHandle.afterProcessDeath().contains("bill-draft:0"), "a committed save clears the draft and its choice")

            val untouched = SavedStateHandle()
            val untouchedSource = editor(untouched).also { models += it }
            runCurrent()
            untouchedSource.edit(name = "[TEST] untouched bill", amount = "11.00")
            runCurrent()
            // An older draft: the category differs from the default, but nothing records that the user chose it.
            val older = SavedStateHandle()
            val olderSource = editor(older).also { models += it }
            runCurrent()
            olderSource.edit(name = "[TEST] older bill", amount = "12.00", category = choice)
            runCurrent()
            older["bill-draft:0"] = olderSource.state.value.toSavedDraft()
            for (h in listOf(untouched, older)) {
                editor(h.afterProcessDeath()).also { models += it }.let { runCurrent(); it.save(); runCurrent() }
            }
            assertEquals(3, bills.observeBills().first().count { it.name.startsWith("[TEST] ") })
            assertEquals(mapOf(choiceId to 1L), prefs.categoryChoices.first())
        } finally { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    }

    @Test fun reselectingTheCurrentCategoryIsRememberedAcrossProcessDeath() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val bills = DemoBills()
        val ledger = DemoLedger(transactions, bills)
        val prefs = preferences()
        val models = mutableListOf<androidx.lifecycle.ViewModel>()
        try {
            // A changed transaction form is already saved as a draft before the current category is picked again.
            val handle = SavedStateHandle()
            val editor = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), savedState = handle,
                categoryPreferences = prefs, computeDispatcher = StandardTestDispatcher(testScheduler)).also { models += it }
            runCurrent()
            editor.edit(title = "[TEST] reselected", amount = "10.00", accountId = 1)
            runCurrent()
            assertNull(handle.loadEditorDraft("editor-draft")!!.explicitCategory)
            val current = editor.state.value
            editor.chooseCategory(current.category)
            runCurrent()
            val restored = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), savedState = handle.afterProcessDeath(),
                categoryPreferences = prefs, computeDispatcher = StandardTestDispatcher(testScheduler)).also { models += it }
            runCurrent()
            restored.save()
            runCurrent()
            assertEquals(mapOf(current.categoryId!! to 1L), prefs.categoryChoices.first())

            // An unchanged existing row: the choice survives without marking any field as edited.
            val row = transactions.observeAll().first().single { it.title == "[TEST] reselected" }
            assertEquals(current.categoryId, row.categoryId)
            val rowHandle = SavedStateHandle()
            val pristine = EditorModel(transactions, row.id, ledger = ledger, apps = DemoAllowList(), savedState = rowHandle,
                categoryPreferences = prefs).also { models += it }
            runCurrent()
            pristine.chooseCategory(row.category)
            runCurrent()
            assertFalse(pristine.state.value.dirty)
            val restoredRow = EditorModel(transactions, row.id, ledger = ledger, apps = DemoAllowList(), savedState = rowHandle.afterProcessDeath(),
                categoryPreferences = prefs).also { models += it }
            runCurrent()
            assertFalse(restoredRow.state.value.dirty, "a remembered choice is not a financial edit")
            restoredRow.save()
            runCurrent()
            assertEquals(mapOf(current.categoryId!! to 2L), prefs.categoryChoices.first())

            // A changed bill form, then the current category picked again.
            val billHandle = SavedStateHandle()
            val bill = BillEditorModel(bills, ledger, 0, savedState = billHandle, categoryPreferences = prefs).also { models += it }
            runCurrent()
            bill.edit(name = "[TEST] reselected bill", amount = "10.00")
            runCurrent()
            assertNull(billHandle.get<androidx.savedstate.SavedState>("bill-draft:0")!!.explicitBillCategory())
            val billCategory = bill.state.value.category
            val billCategoryId = bill.state.value.categoryIds.getValue(billCategory)
            bill.chooseCategory(billCategory)
            runCurrent()
            val restoredBill = BillEditorModel(bills, ledger, 0, savedState = billHandle.afterProcessDeath(), categoryPreferences = prefs)
                .also { models += it }
            runCurrent()
            restoredBill.save()
            runCurrent()
            assertEquals(listOf(current.categoryId!!, row.categoryId!!, billCategoryId).groupingBy { it }.eachCount().mapValues { it.value.toLong() },
                prefs.categoryChoices.first(), "each explicit choice counts exactly once")
        } finally { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    }

    @Test fun aToDoTagSurvivesProcessDeathAndSavesOnTheExpense() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val planner = DemoPlanner()
        val handle = SavedStateHandle()
        val editor = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), planner = planner, savedState = handle,
            computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            assertTrue(editor.state.value.todos.isNotEmpty())
            editor.edit(title = "[TEST] internet", amount = "1699", accountId = 1, todoId = 5)
            editor.edit(type = TransactionType.INCOME)
            assertNull(editor.state.value.todoId, "only an expense can be tagged")
            editor.edit(type = TransactionType.EXPENSE, todoId = 5)
            runCurrent()
            val restored = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), planner = planner,
                savedState = handle.afterProcessDeath(), computeDispatcher = StandardTestDispatcher(testScheduler))
            try {
                runCurrent()
                assertEquals(5L, restored.state.value.todoId)
                restored.save()
                runCurrent()
                assertEquals(5L, transactions.observeAll().first().single { it.title == "[TEST] internet" }.todoId)
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun anEditedExistingTransactionRestoresOverTheStoredRowAndNeverKeepsRawNotificationText() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val captures = DemoCaptures()
        val body = captures.observeLog().first().first { it.id == 1L }.body
        val rowId = transactions.upsert(transactions.byId(2)!!.copy(id = 0, title = "[TEST] captured", captureId = 1L))
        val row = transactions.byId(rowId)!!
        val handle = SavedStateHandle()
        val editor = EditorModel(transactions, row.id, captures, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = handle)
        try {
            runCurrent()
            editor.startEditing()
            editor.edit(title = "[TEST] renamed")
            runCurrent()
            val saved = handle.afterProcessDeath()
            val draft = saved.get<androidx.savedstate.SavedState>("editor-draft")!!
            assertTrue(draft.toEditorDraft()!!.title == "[TEST] renamed")
            assertNotNull(body)
            (draft as Bundle).keySet().forEach { key -> assertFalse(draft.getString(key)?.contains(body!!) == true, "raw text must not reach saved state") }

            val restored = EditorModel(transactions, row.id, captures, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = saved)
            try {
                runCurrent()
                assertEquals("[TEST] renamed", restored.state.value.title)
                assertFalse(restored.state.value.viewing, "unsaved edits reopen in the editor, not the read-only view")
                assertEquals(row.title, restored.state.value.original?.title)
                assertTrue(restored.state.value.dirty)
                assertEquals(body, restored.state.value.sourceText, "the notification text reloads from its capture instead")
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun aSavedFormDoesNotComeBackOnceItsRowIsGone() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val handle = SavedStateHandle()
        handle.storeEditorDraft("editor-draft", EditorDraft("stale", "1.00", "Other", TransactionType.EXPENSE, "2026-03-04", "10:00", 1, null, null, null, "", null))
        val missing = EditorModel(transactions, 987_654L, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = handle)
        try {
            runCurrent()
            assertEquals("Transaction no longer exists.", missing.state.value.error)
            assertEquals("", missing.state.value.title)
            assertFalse(handle.contains("editor-draft"))
        } finally { missing.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun validationOnAnUntouchedFormSurvivesProcessDeath() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val handle = SavedStateHandle()
        val editor = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = handle,
            computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            editor.save()
            runCurrent()
            assertFalse(editor.state.value.dirty)
            assertNotNull(editor.state.value.titleError)
            assertNotNull(editor.state.value.amountError)

            val restored = EditorModel(transactions, 0L, ledger = DemoLedger(transactions), apps = DemoAllowList(), savedState = handle.afterProcessDeath(),
                computeDispatcher = StandardTestDispatcher(testScheduler))
            try {
                runCurrent()
                assertEquals(editor.state.value.error, restored.state.value.error)
                assertEquals(editor.state.value.titleError, restored.state.value.titleError)
                assertEquals(editor.state.value.amountError, restored.state.value.amountError)
                assertFalse(restored.state.value.dirty)
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun budgetEditsComeBackAfterProcessDeathAndSavedBudgetsAreUntouched() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        val handle = SavedStateHandle()
        val model = BudgetsModel(ledger, handle)
        try {
            runCurrent()
            model.monthlyDraft = "25000"
            model.plannedIncomeDraft = "40000"
            model.categoryDrafts[3L] = "1500"
            model.addGroup()
            model.updateGroup(model.groupDrafts!!.single().copy(name = "Needs", amount = "20", percent = true, categoryIds = setOf(3L, 4L)))
            Snapshot.sendApplyNotifications()
            runCurrent()

            val restored = BudgetsModel(ledger, handle.afterProcessDeath())
            try {
                assertEquals("25000", restored.monthlyDraft)
                assertEquals("40000", restored.plannedIncomeDraft)
                assertEquals(mapOf(3L to "1500"), restored.categoryDrafts.toMap())
                val group = restored.groupDrafts!!.single()
                assertEquals(BudgetGroupDraft(group.id, "Needs", "20", true, setOf(3L, 4L)), group)
                // A group added after restoring still gets its own temporary ID.
                restored.addGroup()
                assertEquals(2, restored.groupDrafts!!.map { it.id }.distinct().size)
                // Discarding clears the saved copy too.
                restored.discardDrafts()
                Snapshot.sendApplyNotifications()
                runCurrent()
            } finally { restored.viewModelScope.cancel() }

            model.discardDrafts()
            Snapshot.sendApplyNotifications()
            runCurrent()
            assertFalse(handle.contains("budgets-draft"))
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun billDraftsRestoreFieldsAndValidationWithoutChangingStoredBills() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val bills = DemoBills()
        val ledger = DemoLedger(transactions)
        try {
            for (id in listOf(0L, 1L)) {
                val before = bills.observeBills().first()
                val handle = SavedStateHandle()
                val editor = BillEditorModel(bills, ledger, id, savedState = handle)
                try {
                    runCurrent()
                    editor.edit(name = "[TEST] unfinished", amount = "0.009", due = kotlinx.datetime.LocalDate(2027, 2, 3),
                        repeat = ph.notifly.domain.model.BillRepeat.WEEKLY, category = "Other", accountId = null)
                    editor.save()
                    runCurrent()
                    assertNotNull(editor.state.value.amountError)
                    val restored = BillEditorModel(bills, ledger, id, savedState = handle.afterProcessDeath())
                    try {
                        runCurrent()
                        assertEquals(editor.state.value, restored.state.value)
                        assertEquals(before, bills.observeBills().first(), "restoration never writes a bill")
                    } finally { restored.viewModelScope.cancel() }
                } finally { editor.viewModelScope.cancel(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun debtDraftsRestoreFieldsAndValidationWithoutChangingStoredDebts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val debts = DemoDebts()
        try {
            val existing = debts.observeDebts().first().first().id
            for (id in listOf(0L, existing)) {
                val before = debts.observeDebts().first()
                val handle = SavedStateHandle()
                val editor = DebtEditorModel(debts, transactions, id, savedState = handle)
                try {
                    runCurrent()
                    editor.edit(name = "[TEST] unfinished", counterparty = "[TEST] person", principal = "100.01", total = "90.02",
                        installment = "25.33", count = "3", paidBefore = "1.23", fee = "2.21", feeUpfront = true,
                        direction = ph.notifly.domain.model.DebtDirection.OWED_TO_ME, kind = ph.notifly.domain.model.DebtKind.INSTALLMENT,
                        repeat = ph.notifly.domain.model.BillRepeat.WEEKLY, firstDue = kotlinx.datetime.LocalDate(2027, 2, 3), note = "[TEST] draft")
                    editor.save()
                    runCurrent()
                    assertNotNull(editor.state.value.totalError)
                    val restored = DebtEditorModel(debts, transactions, id, savedState = handle.afterProcessDeath())
                    try {
                        runCurrent()
                        assertEquals(editor.state.value, restored.state.value)
                        assertEquals(before, debts.observeDebts().first(), "restoration never writes a debt")
                    } finally { restored.viewModelScope.cancel() }
                } finally { editor.viewModelScope.cancel(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun successfulBillAndDebtSavesClearPersistedDrafts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions()
        val billHandle = SavedStateHandle()
        val debtHandle = SavedStateHandle()
        val bill = BillEditorModel(DemoBills(), DemoLedger(transactions), 0, savedState = billHandle)
        val debt = DebtEditorModel(DemoDebts(), transactions, 0, savedState = debtHandle)
        try {
            runCurrent()
            bill.edit(name = "[TEST] bill", amount = "123.45")
            debt.edit(name = "[TEST] debt", kind = ph.notifly.domain.model.DebtKind.OPEN, principal = "100", total = "125")
            runCurrent()
            assertTrue(billHandle.contains("bill-draft:0"))
            assertTrue(debtHandle.contains("debt-draft:0"))
            bill.save(); debt.save()
            runCurrent()
            assertFalse(billHandle.afterProcessDeath().contains("bill-draft:0"))
            assertFalse(debtHandle.afterProcessDeath().contains("debt-draft:0"))
        } finally { bill.viewModelScope.cancel(); debt.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun goalDraftsRestoreFieldsAndValidationWithoutRepositoryWrites() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val goals = DemoGoals()
        val ledger = DemoLedger(DemoTransactions())
        val preferences = ph.notifly.data.local.AppPreferences(object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            private val values = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
            override val data = values
            override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(values.value).also { values.value = it }
        })
        try {
            preferences.setPaySchedule(ph.notifly.domain.model.PaySchedule.MonthDays(listOf(15, 30), ph.notifly.domain.model.WeekendRule.AS_SCHEDULED))
            for (id in listOf(0L, 1L)) {
                val before = goals.observeGoals().first()
                val entries = goals.observeEntries().first()
                val handle = SavedStateHandle()
                val editor = GoalEditorModel(goals, ledger, preferences, id, savedState = handle)
                try {
                    runCurrent()
                    editor.edit { copy(name = "[TEST] unfinished", target = "0.009", plan = ph.notifly.domain.model.GoalPlan.BY_CONTRIBUTION,
                        deadline = kotlinx.datetime.LocalDate(2027, 2, 3), perCadence = "bad", cadence = ph.notifly.domain.model.GoalCadence.MONTHLY,
                        accountId = 2L, remind = false, alreadySaved = "bad") }
                    editor.save()
                    runCurrent()
                    assertNotNull(editor.state.value.targetError)
                    assertNotNull(editor.state.value.perCadenceError)
                    assertNotNull(editor.state.value.savedError)
                    val restored = GoalEditorModel(goals, ledger, preferences, id, savedState = handle.afterProcessDeath())
                    try {
                        runCurrent()
                        assertEquals(editor.state.value, restored.state.value)
                        assertEquals(before, goals.observeGoals().first(), "restoration never writes a goal")
                        assertEquals(entries, goals.observeEntries().first(), "restoration never writes an entry")
                    } finally { restored.viewModelScope.cancel() }
                    editor.edit { copy(name = "", target = "100.01", plan = ph.notifly.domain.model.GoalPlan.BY_DATE,
                        deadline = null, perCadence = "25.33", accountId = null, alreadySaved = "1.23") }
                    editor.save()
                    runCurrent()
                    assertNotNull(editor.state.value.nameError)
                    assertNotNull(editor.state.value.deadlineError)
                    val dated = GoalEditorModel(goals, ledger, preferences, id, savedState = handle.afterProcessDeath())
                    try {
                        runCurrent()
                        assertEquals(editor.state.value, dated.state.value)
                    } finally { dated.viewModelScope.cancel() }
                    editor.edit { copy(name = "[TEST] saved", plan = ph.notifly.domain.model.GoalPlan.BY_CONTRIBUTION, remind = false) }
                    editor.save()
                    runCurrent()
                    assertFalse(handle.afterProcessDeath().contains("goal-draft:$id"), "successful saves clear the draft")
                } finally { editor.viewModelScope.cancel(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

}
