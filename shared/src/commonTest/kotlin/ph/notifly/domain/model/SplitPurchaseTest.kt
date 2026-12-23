package ph.notifly.domain.model

import kotlin.test.*
import kotlin.time.Instant

class SplitPurchaseTest {
    private val row = Transaction(1, "[TEST] Split", 1_001, type = TransactionType.EXPENSE,
        status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Instant.fromEpochMilliseconds(0),
        sourceApp = "[TEST] app", captureId = 10, accountId = 1)

    private fun line(amount: Long) = SplitLine(amount, "Other", null, "")

    @Test fun exactLinesPass() {
        assertNull(splitLineError(1_001, listOf(line(1), line(1_000))))
        assertNull(splitLineError(Long.MAX_VALUE, listOf(line(Long.MAX_VALUE - 1), line(1))))
        assertNull(splitLineError(1_001, List(MAX_SPLIT_LINES) { line(if (it == 0) 992 else 1) }))
    }

    @Test fun inexactTooFewTooManyAndNonPositiveLinesFail() {
        assertNotNull(splitLineError(1_001, listOf(line(1), line(999))))
        assertNotNull(splitLineError(1_001, listOf(line(1), line(1_001))))
        assertNotNull(splitLineError(1_001, listOf(line(1_001))))
        assertNull(splitLineError(1_001, listOf(line(1_001)), minimum = 1))
        assertNotNull(splitLineError(1_001, listOf(line(0), line(1_001))))
        assertNotNull(splitLineError(1_001, listOf(line(-1), line(1_002))))
        assertNotNull(splitLineError(Long.MAX_VALUE, listOf(line(Long.MAX_VALUE), line(Long.MAX_VALUE))))
        assertNotNull(splitLineError(1_001, List(MAX_SPLIT_LINES + 1) { line(1) }))
    }

    @Test fun remainingIsExactAndNullWhenAnAmountIsMissing() {
        assertEquals(0L, splitRemaining(1_001, listOf(1L, 1_000L)))
        assertEquals(1_000L, splitRemaining(1_001, listOf(1L, 0L)))
        assertEquals(-1L, splitRemaining(1_001, listOf(1_002L)))
        assertNull(splitRemaining(1_001, listOf(1L, null)))
        assertNull(splitRemaining(Long.MIN_VALUE, listOf(Long.MAX_VALUE, 2L)))
    }

    @Test fun capturedIdentityDoesNotBlockButLinksDo() {
        val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] reference"))
        assertNull(row.splitBlocker())
        assertNull(row.copy(identifiers = reference).splitBlocker())
        assertNull(row.copy(todoId = 3).splitBlocker())
        listOf(row.copy(type = TransactionType.TRANSFER, toAccountId = 2),
            row.copy(status = TransactionStatus.DUPLICATE), row.copy(id = 0))
            .forEach { assertNotNull(it.splitBlocker()) }
    }
}
