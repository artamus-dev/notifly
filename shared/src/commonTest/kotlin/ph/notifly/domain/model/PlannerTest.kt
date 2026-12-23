package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ZONE = TimeZone.of("Asia/Manila")
private val EPOCH = Instant.fromEpochMilliseconds(0)
private fun day(text: String) = LocalDate.parse(text)

private val FUEL = Category(10, "[TEST] Fuel", TransactionType.EXPENSE)
private val FUEL_PREMIUM = Category(11, "[TEST] Premium fuel", TransactionType.EXPENSE, parentId = 10)
private val FOOD = Category(20, "[TEST] Food", TransactionType.EXPENSE)
private val CATEGORIES = listOf(FUEL, FUEL_PREMIUM, FOOD)

private fun spend(id: Long, minor: Long, on: String, categoryId: Long? = FUEL.id, category: String = "",
                  status: TransactionStatus = TransactionStatus.CONFIRMED, accountId: Long = 1, at: LocalTime = LocalTime(12, 0),
                  type: TransactionType = TransactionType.EXPENSE, todoId: Long? = null) =
    Transaction(id = id, title = "[TEST] spend $id", amountMinor = minor, type = type, status = status, category = category,
        categoryId = categoryId, occurredAt = day(on).atTime(at).toInstant(ZONE), sourceApp = null, captureId = null, accountId = accountId,
        todoId = todoId)

private fun todo(kind: TodoKind = TodoKind.CHECK, period: TodoPeriod = TodoPeriod.MONTHLY, startedOn: String = "2026-11-03",
                 repeats: Boolean = true, categoryId: Long? = null, accountId: Long? = null, count: Int? = null,
                 minEach: Long? = null, target: Long? = null, doneFor: LocalDate? = null) =
    Todo(1, "[TEST] mission", period, kind, categoryId, accountId, count, minEach, target, repeats, doneFor, day(startedOn), EPOCH)

class PlannerTest {
    @Test fun periodsStartOnMondayAndTheFirst() {
        // 2026-11-03 is a Tuesday.
        assertEquals(day("2026-11-03"), TodoPeriod.DAILY.start(day("2026-11-03")))
        assertEquals(day("2026-11-02"), TodoPeriod.WEEKLY.start(day("2026-11-03")))
        assertEquals(day("2026-11-08"), TodoPeriod.WEEKLY.end(day("2026-11-03")))
        assertEquals(day("2026-11-02"), TodoPeriod.WEEKLY.start(day("2026-11-08")))
        assertEquals(day("2026-11-01"), TodoPeriod.MONTHLY.start(day("2026-11-30")))
        assertEquals(day("2028-02-29"), TodoPeriod.MONTHLY.end(day("2028-02-10")))
    }

    @Test fun oneOffsEndWithTheirPeriodAndRepeatingOnesNever() {
        val oneOff = todo(period = TodoPeriod.WEEKLY, startedOn = "2026-11-03", repeats = false)
        assertFalse(oneOff.endedBy(day("2026-11-08")))
        assertTrue(oneOff.endedBy(day("2026-11-09")))
        assertEquals(day("2026-11-02")..day("2026-11-08"), oneOff.windowOn(day("2026-12-25")))
        val repeating = oneOff.copy(repeats = true)
        assertFalse(repeating.endedBy(day("2027-01-01")))
        assertEquals(day("2026-12-28")..day("2027-01-03"), repeating.windowOn(day("2027-01-01")))
    }

    @Test fun countingNeedsTheMinimumEachAndOnlyConfirmedCount() {
        val promo = todo(TodoKind.SPEND_COUNT, categoryId = FUEL.id, count = 3, minEach = 50_000)
        val rows = listOf(
            spend(1, 50_000, "2026-11-01"),                                          // exactly the minimum counts
            spend(2, 49_999, "2026-11-02"),                                          // a centavo short does not
            spend(3, 80_000, "2026-11-03", status = TransactionStatus.NEEDS_REVIEW), // in review: shown, not counted
            spend(4, 90_000, "2026-10-31"),                                          // last month
            spend(5, 70_000, "2026-11-03", type = TransactionType.TRANSFER),         // unlinked transfers never count
            spend(6, 60_000, "2026-11-04", categoryId = FOOD.id),                    // another category
        )
        val p = todoProgress(promo, rows, CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertEquals(listOf(1L), p.counted.map { it.id })
        assertEquals(listOf(3L), p.pending.map { it.id })
        assertFalse(p.done)
        assertEquals(2, p.countLeft)
        assertEquals(0.333f, p.fraction)
        val reached = todoProgress(promo, rows + spend(7, 50_000, "2026-11-05") + spend(8, 51_000, "2026-11-05"), CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertTrue(reached.done)
        assertEquals(1f, reached.fraction)
    }

    @Test fun totalsIncludeSubcategoriesAndNameOnlyRowsButNotOtherAccounts() {
        val groceries = todo(TodoKind.SPEND_TOTAL, categoryId = FUEL.id, accountId = 1, target = 1_500_000)
        val rows = listOf(
            spend(1, 600_000, "2026-11-01"),
            spend(2, 400_000, "2026-11-02", categoryId = FUEL_PREMIUM.id),
            spend(3, 300_000, "2026-11-03", categoryId = null, category = "[test] fuel"),
            spend(4, 900_000, "2026-11-03", accountId = 2),
            spend(5, 100_000, "2026-11-03", categoryId = null, category = FOOD.name),
        )
        val p = todoProgress(groceries, rows, CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertEquals(1_300_000, p.doneMinor)
        assertEquals(200_000, p.leftMinor)
        assertEquals(0.866f, p.fraction)
        assertFalse(p.done)
        assertTrue(todoProgress(groceries, rows + spend(6, 200_000, "2026-11-30"), CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).done)
    }

    @Test fun sharesStayExactForAmountsTooLargeToMultiply() {
        val huge = 100_000_000_000_000_000L // ₱1 quadrillion: accepted, and ×1000 overflows a Long
        val total = todo(TodoKind.SPEND_TOTAL, target = huge)
        assertEquals(1f, todoProgress(total, listOf(spend(1, huge, "2026-11-03")), CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).fraction)
        assertEquals(0.5f, todoProgress(total, listOf(spend(1, huge / 2, "2026-11-03")), CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).fraction)
        assertEquals(0f, todoProgress(total, emptyList(), CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).fraction)
        assertEquals(999, scaledShare(huge - 1, huge, 1000))
        assertEquals(99, scaledShare(huge - 1, huge, 100))
        assertEquals(499, scaledShare(Long.MAX_VALUE / 2, Long.MAX_VALUE, 1000))
        assertEquals(1000, scaledShare(Long.MAX_VALUE, Long.MAX_VALUE, 1000))
        assertEquals(1000, scaledShare(huge * 2, huge, 1000))
        assertEquals(866, scaledShare(1_300_000, 1_500_000, 1000))
        assertEquals(0, scaledShare(-5, huge, 1000))
        assertEquals(0, scaledShare(5, 0, 1000))
    }

    @Test fun anExpenseLateOnTheLastDayCountsInTheLocalDay() {
        val daily = todo(TodoKind.SPEND_COUNT, period = TodoPeriod.DAILY, count = 1)
        val late = spend(1, 10_000, "2026-11-03", categoryId = null, at = LocalTime(23, 59))
        assertTrue(todoProgress(daily, listOf(late), CATEGORIES, day("2026-11-03"), ZONE, emptyMap()).done)
        assertFalse(todoProgress(daily, listOf(late), CATEGORIES, day("2026-11-04"), ZONE, emptyMap()).done)
    }

    @Test fun aTickLastsOnlyForThePeriodItWasGivenFor() {
        val weekly = todo(period = TodoPeriod.WEEKLY, doneFor = day("2026-11-02"))
        assertTrue(todoProgress(weekly, emptyList(), CATEGORIES, day("2026-11-08"), ZONE, emptyMap()).done)
        assertFalse(todoProgress(weekly, emptyList(), CATEGORIES, day("2026-11-09"), ZONE, emptyMap()).done)
    }

    @Test fun aTaggedExpenseCountsWhateverItsCategoryOrAccountButOnlyInItsWindow() {
        val promo = todo(TodoKind.SPEND_COUNT, categoryId = FUEL.id, accountId = 1, count = 5, minEach = 50_000)
        val rows = listOf(
            spend(1, 60_000, "2026-11-03", categoryId = FOOD.id, accountId = 2, todoId = 1),   // tagged: scope bypassed
            spend(2, 40_000, "2026-11-03", categoryId = FOOD.id, todoId = 1),                  // tagged, under the minimum
            spend(3, 60_000, "2026-10-31", todoId = 1),                                        // tagged, last month
            spend(4, 60_000, "2026-11-03", type = TransactionType.TRANSFER, todoId = 1),       // tagged transfer
            spend(5, 60_000, "2026-11-03", categoryId = FOOD.id, todoId = 2),                  // tagged elsewhere
            spend(6, 60_000, "2026-11-04"),                                                    // untagged match
        )
        assertEquals(listOf(6L, 1L, 4L), todoProgress(promo, rows, CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).counted.map { it.id })
    }

    @Test fun explicitlyLinkedTransfersCountOnceWithoutFeesForEveryKind() {
        val payment = spend(1, 50_000, "2026-11-03", categoryId = FOOD.id, accountId = 2,
            type = TransactionType.TRANSFER, todoId = 1).copy(toAccountId = 3, feeMinor = 2_500)
        val todos = listOf(todo(),
            todo(TodoKind.SPEND_COUNT, categoryId = FUEL.id, accountId = 1, count = 1, minEach = 50_000),
            todo(TodoKind.SPEND_TOTAL, categoryId = FUEL.id, accountId = 1, target = 50_000))
        for (todo in todos) {
            val p = todoProgress(todo, listOf(payment), CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
            assertTrue(p.done, todo.kind.name)
            assertEquals(1, p.countDone)
            assertEquals(50_000L, p.doneMinor)
            for (excluded in listOf(payment.copy(todoId = null), payment.copy(todoId = 2), payment.copy(type = TransactionType.INCOME))) {
                assertFalse(todoProgress(todo, listOf(excluded), CATEGORIES, day("2026-11-05"), ZONE, emptyMap()).done)
            }
        }
    }

    @Test fun linkedTransfersStillRespectMinimumStatusAndPeriod() {
        val target = todo(TodoKind.SPEND_COUNT, count = 2, minEach = 50_000)
        val payment = spend(1, 50_000, "2026-11-30", at = LocalTime(23, 59), type = TransactionType.TRANSFER, todoId = 1)
        val rows = listOf(payment,
            payment.copy(id = 2, amountMinor = 49_999, feeMinor = 2_500),
            payment.copy(id = 3, status = TransactionStatus.NEEDS_REVIEW),
            payment.copy(id = 4, status = TransactionStatus.DUPLICATE),
            spend(5, 50_000, "2026-10-31", type = TransactionType.TRANSFER, todoId = 1),
            spend(6, 50_000, "2026-12-01", type = TransactionType.TRANSFER, todoId = 1))
        val p = todoProgress(target, rows, CATEGORIES, day("2026-11-30"), ZONE, emptyMap())
        assertEquals(listOf(1L), p.counted.map { it.id })
        assertEquals(listOf(3L), p.pending.map { it.id })
        assertEquals(50_000L, p.pendingMinor)
        assertFalse(p.done)
        val confirmed = rows.map { if (it.id == 3L) it.copy(status = TransactionStatus.CONFIRMED) else it }
        assertTrue(todoProgress(target, confirmed, CATEGORIES, day("2026-11-30"), ZONE, emptyMap()).done)
    }

    @Test fun transferLinkChangesRecalculateCompletionWithoutRemovingManualChecks() {
        val payment = spend(1, 50_000, "2026-11-03", type = TransactionType.TRANSFER, todoId = 1)
        for (period in TodoPeriod.entries) {
            val check = todo(period = period)
            fun progress(rows: List<Transaction>, task: Todo = check) = todoProgress(task, rows, CATEGORIES, day("2026-11-03"), ZONE, emptyMap())
            assertTrue(progress(listOf(payment)).doneByTag)
            val changedRows = listOf(emptyList(), listOf(payment.copy(todoId = null)),
                listOf(payment.copy(occurredAt = day("2026-12-01").atTime(12, 0).toInstant(ZONE))),
                listOf(payment.copy(status = TransactionStatus.DUPLICATE)),
                listOf(payment.copy(status = TransactionStatus.NEEDS_REVIEW)))
            for (rows in changedRows) {
                assertFalse(progress(rows).done)
                assertTrue(progress(rows, check.copy(doneFor = period.start(day("2026-11-03")))).done)
            }
        }
        assertTrue(todoProgress(todo(repeats = false), listOf(payment), CATEGORIES, day("2026-12-01"), ZONE, emptyMap()).done)
        assertFalse(todoProgress(todo(), listOf(payment), CATEGORIES, day("2026-12-01"), ZONE, emptyMap()).done)
    }

    @Test fun aTaggedConfirmedExpenseTicksATickOffToDo() {
        val bill = todo(period = TodoPeriod.MONTHLY)
        val untagged = todoProgress(bill, listOf(spend(1, 169_900, "2026-11-03", categoryId = FOOD.id)), CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertFalse(untagged.done)
        val pending = todoProgress(bill, listOf(spend(1, 169_900, "2026-11-03", status = TransactionStatus.NEEDS_REVIEW, todoId = 1)),
            CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertFalse(pending.done)
        assertEquals(1, pending.countPending)
        val paid = todoProgress(bill, listOf(spend(1, 169_900, "2026-11-03", todoId = 1)), CATEGORIES, day("2026-11-05"), ZONE, emptyMap())
        assertTrue(paid.done)
        assertTrue(paid.doneByTag)
        assertEquals(1f, paid.fraction)
        assertFalse(todoProgress(bill, listOf(spend(1, 169_900, "2026-11-03", todoId = 1)), CATEGORIES, day("2026-12-01"), ZONE, emptyMap()).done)
    }

    @Test fun aSplitPurchaseCountsOnceAndMeetsTheMinimumWithItsMatchingLines() {
        val promo = todo(TodoKind.SPEND_COUNT, categoryId = FUEL.id, count = 2, minEach = 50_000)
        val rows = listOf(
            spend(1, 30_000, "2026-11-01"), spend(2, 20_000, "2026-11-01", categoryId = FUEL_PREMIUM.id), // 500 together
            spend(3, 90_000, "2026-11-01", categoryId = FOOD.id),                                        // out of scope
            spend(4, 30_000, "2026-11-02"), spend(5, 70_000, "2026-11-02", categoryId = FOOD.id),        // only 300 in scope
        )
        val purchases = mapOf(1L to 1L, 2L to 1L, 3L to 1L, 4L to 4L, 5L to 4L)
        fun progress(exclusions: List<MissionTransactionExclusion> = emptyList()) =
            todoProgress(promo, rows, CATEGORIES, day("2026-11-05"), ZONE, purchases, exclusions)
        assertEquals(setOf(1L, 2L), progress().counted.map { it.id }.toSet())
        assertEquals(1, progress().countDone)
        assertEquals(50_000L, progress().doneMinor)
        val excluded = progress(listOf(MissionTransactionExclusion(1, 2)))
        assertEquals(0, excluded.countDone)
        assertEquals(setOf(1L, 2L, 3L), excluded.excludedIds)
        // Tagging the purchase brings in the lines outside the category, so it meets the minimum.
        assertTrue(progress().canAttach(rows[3], rows, ZONE))
        assertFalse(progress().canAttach(rows[2], rows, ZONE)) // already counted through its siblings
        assertEquals(listOf(4L, 5L), progress().attachable(rows.drop(2), rows, ZONE).map { it.id })
    }

    @Test fun spendingTotalsKeepPerLineAmountsAndExclusions() {
        val total = todo(TodoKind.SPEND_TOTAL, target = 100_000)
        val rows = listOf(spend(1, 30_000, "2026-11-01"), spend(2, 20_000, "2026-11-01"))
        val purchases = mapOf(1L to 1L, 2L to 1L)
        fun progress(exclusions: List<MissionTransactionExclusion> = emptyList()) =
            todoProgress(total, rows, CATEGORIES, day("2026-11-05"), ZONE, purchases, exclusions)
        assertEquals(50_000L, progress().doneMinor)
        assertEquals(30_000L, progress(listOf(MissionTransactionExclusion(1, 2))).doneMinor)
    }

    @Test fun validationRejectsMismatchedTargets() {
        todo().validate()
        todo(TodoKind.SPEND_COUNT, count = 5, minEach = 50_000).validate()
        todo(TodoKind.SPEND_TOTAL, target = 1).validate()
        assertFailsWith<IllegalArgumentException> { todo().copy(title = " ").validate() }
        assertFailsWith<IllegalArgumentException> { todo().copy(title = "x".repeat(TODO_TITLE_MAX + 1)).validate() }
        assertFailsWith<IllegalArgumentException> { todo(categoryId = FUEL.id).validate() }
        assertFailsWith<IllegalArgumentException> { todo(TodoKind.SPEND_COUNT, count = 0).validate() }
        assertFailsWith<IllegalArgumentException> { todo(TodoKind.SPEND_COUNT, count = TODO_COUNT_MAX + 1).validate() }
        assertFailsWith<IllegalArgumentException> { todo(TodoKind.SPEND_COUNT, count = 2, minEach = 0).validate() }
        assertFailsWith<IllegalArgumentException> { todo(TodoKind.SPEND_TOTAL, target = 0).validate() }
        assertFailsWith<IllegalArgumentException> { todo(TodoKind.SPEND_TOTAL, target = 100, count = 2).validate() }
    }

    @Test fun notesNeedTextAndUseTheFirstLineWhenUntitled() {
        val note = Note(title = "", body = "  Promo ends Friday\nSpend ₱500 on fuel", createdAt = EPOCH, updatedAt = EPOCH)
        note.validate()
        assertEquals("Promo ends Friday", note.heading)
        assertFailsWith<IllegalArgumentException> { note.copy(body = " \n ").validate() }
        assertFailsWith<IllegalArgumentException> { note.copy(body = "x".repeat(NOTE_BODY_MAX + 1)).validate() }
    }
}
