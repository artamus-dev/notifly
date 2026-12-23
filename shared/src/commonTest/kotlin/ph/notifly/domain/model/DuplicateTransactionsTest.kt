package ph.notifly.domain.model

import kotlin.test.*
import kotlin.time.Instant

class DuplicateTransactionsTest {
    private fun row(id: Long, vararg references: String) = Transaction(id = id, title = "[TEST] receipt", amountMinor = 12_345,
        type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
        occurredAt = Instant.fromEpochMilliseconds(0), sourceApp = null, captureId = null, accountId = 1,
        identifiers = references.map { NotificationIdentifier(IdentifierType.REFERENCE, it) })

    @Test fun referenceNormalizationIsConservativeAndMoneyIsExact() {
        val original = row(1, "AbC/001")
        assertTrue(original.hasDuplicateReference(row(2, "  AbC/001 \t")))
        listOf(row(2), row(2, " "), row(2, "abc/001"), row(2, "AbC001"), row(2, "AbC /001"),
            row(2, "AbC/001").copy(amountMinor = 12_346), row(2, "AbC/001").copy(currency = "USD"),
            row(2).copy(identifiers = listOf(NotificationIdentifier(IdentifierType.ORDER, "AbC/001"))),
            row(2).copy(identifiers = listOf(NotificationIdentifier(IdentifierType.TRANSACTION, "AbC/001"))))
            .forEach { assertFalse(original.hasDuplicateReference(it)) }
        val huge = original.copy(amountMinor = Long.MAX_VALUE)
        assertFalse(huge.hasDuplicateReference(huge.copy(id = 2, amountMinor = Long.MAX_VALUE - 1)))
    }

    @Test fun groupsIncludeTransitiveReferencesAndAnyNumberOfCandidates() {
        val rows = listOf(row(1, "A"), row(2, "B"), row(3, "A", "B").copy(status = TransactionStatus.DUPLICATE), row(4, "C"))
        assertEquals(setOf(1L, 2L, 3L), duplicateGroup(rows[0], rows).map { it.id }.toSet())
        assertEquals(setOf(1L, 2L, 3L), duplicateGroup(rows[1], rows).map { it.id }.toSet())
        assertTrue(duplicateGroup(rows[0], rows).requiresDuplicateResolution())
        assertFalse(duplicateGroup(rows[3], rows).requiresDuplicateResolution())
    }

    @Test fun duplicateExpenseNeverAdvancesATaggedTodo() {
        val date = kotlinx.datetime.LocalDate(1970, 1, 1)
        val todo = Todo(id = 1, title = "[TEST] spending", period = TodoPeriod.MONTHLY, kind = TodoKind.SPEND_TOTAL,
            targetMinor = 12_345, startedOn = date, createdAt = Instant.fromEpochMilliseconds(0))
        val duplicate = row(1, "TEST/001").copy(status = TransactionStatus.DUPLICATE, todoId = 1)
        val progress = todoProgress(todo, listOf(duplicate), emptyList(), date, kotlinx.datetime.TimeZone.UTC, emptyMap())
        assertTrue(progress.counted.isEmpty())
        assertFalse(progress.done)
    }
}
