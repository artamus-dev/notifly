package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ZONE = TimeZone.UTC
private val EPOCH = Instant.fromEpochMilliseconds(0)
private val TODAY = LocalDate(2026, 11, 3)
private val FUEL = Category(1, "[TEST] Fuel", TransactionType.EXPENSE)
private val CARD = Account(5, "[TEST] Card", AccountType.CARD)

private fun spend(id: Long, minor: Long, status: TransactionStatus = TransactionStatus.CONFIRMED) =
    Transaction(id = id, title = "[TEST] spend", amountMinor = minor, type = TransactionType.EXPENSE, status = status, category = "",
        categoryId = FUEL.id, occurredAt = TODAY.atStartOfDayIn(ZONE), sourceApp = null, captureId = null, accountId = CARD.id)

private fun state(todos: List<Todo>, rows: List<Transaction>, hidden: Boolean = false) =
    plannerState(todos, emptyList(), rows, listOf(FUEL), listOf(CARD), hidden, TODAY, emptyMap(), ZONE)

class PlannerTextTest {
    @Test fun attachmentReusesWindowMinimumAndTagRules() {
        val todo = Todo(9, "[TEST] Attach", TodoPeriod.DAILY, TodoKind.SPEND_COUNT,
            accountId = 99, categoryId = 99, targetCount = 2, minEachMinor = 500,
            startedOn = TODAY, createdAt = EPOCH)
        val progress = todoProgress(todo, emptyList(), emptyList(), TODAY, ZONE, emptyMap())
        val expense = spend(20, 500)
        assertTrue(progress.canAttach(expense, emptyList(), ZONE)) // Explicit tags override account/category.
        assertTrue(progress.canAttach(expense.copy(status = TransactionStatus.NEEDS_REVIEW), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(amountMinor = 499), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(amountMinor = 0), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(type = TransactionType.INCOME), emptyList(), ZONE))
        assertTrue(progress.canAttach(expense.copy(type = TransactionType.TRANSFER, toAccountId = 6), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(type = TransactionType.TRANSFER, status = TransactionStatus.DUPLICATE), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(todoId = 77), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(todoId = todo.id), emptyList(), ZONE))
        assertFalse(progress.canAttach(expense.copy(occurredAt = EPOCH), emptyList(), ZONE))
        // A row the to-do already lists by category stays out of the candidates, confirmed or in review.
        val byCategory = todo.copy(accountId = null, categoryId = FUEL.id)
        for (status in listOf(TransactionStatus.CONFIRMED, TransactionStatus.NEEDS_REVIEW)) {
            val listed = expense.copy(status = status)
            assertFalse(todoProgress(byCategory, listOf(listed), listOf(FUEL), TODAY, ZONE, emptyMap()).canAttach(listed, emptyList(), ZONE))
            val transfer = listed.copy(type = TransactionType.TRANSFER, toAccountId = 6)
            assertTrue(todoProgress(byCategory, listOf(transfer), listOf(FUEL), TODAY, ZONE, emptyMap()).canAttach(transfer, emptyList(), ZONE))
        }
    }

    @Test fun detailStateUpdatesWithTagsReviewConfirmationAndDeletion() {
        val todo = Todo(9, "[TEST] Check", TodoPeriod.DAILY, startedOn = TODAY, createdAt = EPOCH)
        val pending = spend(20, 500, TransactionStatus.NEEDS_REVIEW).copy(todoId = todo.id)
        val initial = state(listOf(todo), listOf(pending))
        assertEquals(listOf(pending), initial.progress(todo.id)!!.pending)
        assertEquals(0, initial.progress(todo.id)!!.countDone)
        assertEquals(listOf(pending), initial.transactions)
        val confirmed = pending.copy(status = TransactionStatus.CONFIRMED)
        val updated = state(listOf(todo), listOf(confirmed)).progress(todo.id)!!
        assertEquals(listOf(confirmed), updated.counted)
        assertTrue(updated.doneByTag)
        assertEquals(500L, updated.doneMinor)
        assertEquals(0, updated.countPending)
        assertFalse(state(listOf(todo), emptyList()).progress(todo.id)!!.done)
        assertFalse(state(listOf(todo), listOf(confirmed.copy(todoId = null))).progress(todo.id)!!.done)
    }

    private val promo = Todo(1, "[TEST] Fuel promo", TodoPeriod.MONTHLY, TodoKind.SPEND_COUNT, categoryId = FUEL.id, accountId = CARD.id,
        targetCount = 5, minEachMinor = 50_000, startedOn = TODAY, createdAt = EPOCH)
    private val total = Todo(2, "[TEST] Groceries", TodoPeriod.MONTHLY, TodoKind.SPEND_TOTAL, categoryId = FUEL.id,
        targetMinor = 1_500_000, startedOn = TODAY, createdAt = EPOCH)
    private val check = Todo(3, "[TEST] Log cash", TodoPeriod.DAILY, startedOn = TODAY, createdAt = EPOCH)

    @Test fun countLineNamesProgressScopeMinimumAndReviewApart() {
        val s = state(listOf(promo), listOf(spend(1, 60_000), spend(2, 70_000), spend(3, 80_000, TransactionStatus.NEEDS_REVIEW)))
        val p = s.todos.single()
        assertEquals("[TEST] Fuel · [TEST] Card · ₱500.00+ each · 1 in review", todoLine(p, s.categories, s.accounts, hidden = false))
        assertEquals("[TEST] Fuel · [TEST] Card · minimum each · 1 in review", todoLine(p, s.categories, s.accounts, hidden = true))
        assertEquals("2/5", p.figure())
        val bare = state(listOf(promo.copy(categoryId = null, accountId = null, minEachMinor = null)), emptyList()).todos.single()
        assertEquals("Expenses or linked transfers", todoLine(bare, s.categories, s.accounts, hidden = false))
    }

    @Test fun totalLineHidesAmountsButKeepsThePercentage() {
        val s = state(listOf(total), listOf(spend(1, 820_000), spend(2, 120_000, TransactionStatus.NEEDS_REVIEW)))
        val p = s.todos.single()
        assertEquals("₱8,200.00 of ₱15,000.00 · [TEST] Fuel · ₱1,200.00 in review", todoLine(p, s.categories, s.accounts, hidden = false))
        val hiddenLine = todoLine(p, s.categories, s.accounts, hidden = true)
        assertEquals("[TEST] Fuel · 1 in review", hiddenLine)
        assertFalse(hiddenLine.contains("₱"))
        assertEquals("54%", p.figure())
        val huge = 100_000_000_000_000_000L
        assertEquals("100%", state(listOf(total.copy(targetMinor = huge)), listOf(spend(1, huge))).todos.single().figure())
        assertEquals("50%", state(listOf(total.copy(targetMinor = huge)), listOf(spend(1, huge / 2))).todos.single().figure())
        assertEquals("0%", state(listOf(total), emptyList()).todos.single().figure())
    }

    @Test fun editingKeepsATickOnlyForTheSameCheckPeriod() {
        val tickedFirst = check.copy(doneFor = LocalDate(2026, 11, 1))   // a Sunday, and the 1st of the month
        val tickedMonday = check.copy(doneFor = LocalDate(2026, 11, 2))
        assertEquals(LocalDate(2026, 11, 1), keptTick(tickedFirst, TodoKind.CHECK, TodoPeriod.DAILY))
        assertNull(keptTick(tickedFirst, TodoKind.CHECK, TodoPeriod.MONTHLY))
        assertNull(keptTick(tickedMonday, TodoKind.CHECK, TodoPeriod.WEEKLY))
        assertNull(keptTick(tickedFirst, TodoKind.SPEND_COUNT, TodoPeriod.DAILY))
        assertNull(keptTick(null, TodoKind.CHECK, TodoPeriod.DAILY))
    }

    @Test fun checkLineSaysWhetherItRepeatsAndOpenItemsComeFirst() {
        val done = check.copy(id = 4, title = "[TEST] Done", doneFor = TODAY)
        val oneOff = check.copy(id = 5, repeats = false)
        val s = state(listOf(done, check, oneOff), emptyList())
        assertEquals(listOf(3L, 5L, 4L), s.todos.map { it.todo.id })
        assertEquals("Open · Every day", todoLine(s.todos[0], s.categories, s.accounts, false))
        assertEquals("Open · Today only", todoLine(s.todos[1], s.categories, s.accounts, false))
        assertEquals("Done · Every day", todoLine(s.todos[2], s.categories, s.accounts, false))
        assertNull(s.todos[0].figure())
    }

    @Test fun endedOneOffsLeaveTheCurrentLists() {
        val lastWeek = check.copy(period = TodoPeriod.WEEKLY, repeats = false, startedOn = LocalDate(2026, 10, 27))
        val s = state(listOf(lastWeek, promo), emptyList())
        assertEquals(listOf(promo.id), s.todos.map { it.todo.id })
        assertEquals(listOf(lastWeek.id), s.ended.map { it.todo.id })
        assertEquals(emptyList(), s.of(TodoPeriod.WEEKLY))
    }

    @Test fun removedCategoriesAndAccountsAreNamedAsRemoved() {
        assertEquals("Removed category · Removed account", todoScope(promo, emptyMap(), emptyMap()))
        assertEquals("Expenses or linked transfers", todoScope(promo.copy(categoryId = null, accountId = null), emptyMap(), emptyMap()))
    }

    @Test fun transferCompletionNamesALinkedTransactionAndHidesAmounts() {
        val payment = spend(1, 500).copy(type = TransactionType.TRANSFER, toAccountId = 6, feeMinor = 100, todoId = check.id)
        val s = state(listOf(check), listOf(payment), hidden = true)
        assertEquals("Done by a linked transaction · Every day", todoLine(s.todos.single(), s.categories, s.accounts, hidden = true))
        assertEquals(500L, s.todos.single().doneMinor)
    }

    @Test fun notePreviewSkipsTheLineUsedAsHeading() {
        val untitled = Note(title = "", body = "Promo\nfive fuel top-ups\nby Friday", createdAt = EPOCH, updatedAt = EPOCH)
        assertEquals("five fuel top-ups by Friday", untitled.preview())
        assertEquals("Promo five fuel top-ups by Friday", untitled.copy(title = "Card").preview())
    }
}
