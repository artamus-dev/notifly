package ph.notifly.domain.model

import kotlin.test.*
import kotlin.time.Instant

class SplitPartTest {
    private val row = Transaction(1, "[TEST] Split", 1_001, type = TransactionType.EXPENSE,
        status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Instant.fromEpochMilliseconds(0),
        sourceApp = "[TEST] app", captureId = 10, accountId = 1)

    @Test fun partKeepsDateCategoryAccountAndStatusWithoutCaptureIdentity() {
        val part = row.splitPart(1)
        assertEquals(1L, part.amountMinor)
        assertEquals(row.status, part.status)
        assertEquals(row.accountId, part.accountId)
        assertEquals(row.category, part.category)
        assertEquals(row.occurredAt, part.occurredAt)
        assertEquals(0L, part.id)
        assertNull(part.captureId)
        assertNull(part.sourceApp)
    }

    @Test fun invalidAndLinkedRowsAreRejected() {
        listOf(-1L, 0L, row.amountMinor, Long.MAX_VALUE).forEach { assertFailsWith<IllegalArgumentException> { row.splitPart(it) } }
        listOf(row.copy(type = TransactionType.TRANSFER, toAccountId = 2), row.copy(todoId = 3),
            row.copy(identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] reference"))))
            .forEach { assertFailsWith<IllegalArgumentException> { it.splitPart(1) } }
    }
}
