package ph.notifly.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class UndoStackTest {
    private fun event(text: String, retry: Boolean = false, undo: suspend () -> Unit) = UiEvent.Message(text, onUndo = undo, retryUndo = retry)
    private suspend fun UndoStack.undo() = undo { fail("Only a transaction message restores a transaction") }

    @Test fun undoesNewestFirst() = runTest {
        val undone = mutableListOf<Int>()
        val stack = UndoStack()
        stack.push(event("one") { undone += 1 }, "a")
        stack.push(event("two") { undone += 2 }, "a")
        assertEquals(2, stack.size)
        assertEquals("two", stack.latest?.text)
        assertNull(stack.undo())
        assertNull(stack.undo())
        assertNull(stack.undo())
        assertEquals(listOf(2, 1), undone)
        assertEquals(0, stack.size)
    }

    @Test fun leavingTheScreenDropsOldActionsButNotOneMadeOnTheNewScreen() = runTest {
        val stack = UndoStack()
        stack.push(event("old") {}, "a")
        stack.push(event("new") {}, "b")
        // The screen reports itself only after the message that followed the navigation.
        stack.show("b")
        assertEquals(1, stack.size)
        assertEquals("new", stack.latest?.text)
        stack.show("c")
        assertEquals(0, stack.size)
    }

    @Test fun transientFailureOfAnAtomicActionCanBeRetried() = runTest {
        var attempts = 0
        val stack = UndoStack()
        stack.push(event("deleted", retry = true) { if (++attempts == 1) error("storage") }, "a")
        assertEquals("Couldn't undo that. Try again.", stack.undo())
        assertEquals(1, stack.size)
        assertFalse(stack.busy)
        assertNull(stack.undo())
        assertEquals(2, attempts)
        assertEquals(0, stack.size)
    }

    @Test fun conflictsAndPartialActionsAreNotRetried() = runTest {
        val stack = UndoStack()
        stack.push(event("deleted", retry = true) { throw IllegalArgumentException("Related data changed.") }, "a")
        assertEquals("Related data changed.", stack.undo())
        assertEquals(0, stack.size)
        stack.push(event("changed") { throw IllegalArgumentException("Callback details") }, "a")
        assertEquals("Couldn't undo that. It may have changed since.", stack.undo())
        stack.push(event("changed") { error("failure") }, "a")
        assertEquals("Couldn't undo that. It may have changed since.", stack.undo())
        assertEquals(0, stack.size)
    }

    @Test fun cancellationPropagates() = runTest {
        val stack = UndoStack()
        stack.push(event("deleted", retry = true) { throw CancellationException("cancel") }, "a")
        assertFailsWith<CancellationException> { stack.undo() }
        assertFalse(stack.busy)
    }
}
