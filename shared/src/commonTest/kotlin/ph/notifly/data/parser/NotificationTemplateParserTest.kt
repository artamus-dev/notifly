package ph.notifly.data.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.TransactionType

class NotificationTemplateParserTest {
    private val parser = NotificationTemplateParser()
    private val expense = NotificationTemplate(
        sourceApp = "ph.test.bank",
        pattern = "[TEST] Paid PHP {amount} to [TEST] STORE",
        type = TransactionType.EXPENSE,
        merchant = "[TEST] Store",
    )

    @Test
    fun exactSyntheticExampleProducesOnlyAReviewDraft() {
        val parsed = assertIs<ParseOutcome.Parsed>(parser.parse(
            "[TEST] Paid PHP 1,250.50 to [TEST] STORE",
            listOf(expense),
        ))

        assertEquals(125_050L, parsed.draft.amountMinor)
        assertEquals(TransactionType.EXPENSE, parsed.draft.type)
        assertTrue(parsed.draft.needsReview)
        assertTrue(parsed.reason.contains("Confirm"))
        assertTrue(!parsed.reason.contains("1,250.50"))
    }

    @Test
    fun conflictingTemplateMatchesStayUnrecognized() {
        val overlap = expense.copy(type = TransactionType.INCOME)

        val result = assertIs<ParseOutcome.Unrecognized>(parser.parse(
            "[TEST] Paid PHP 125.00 to [TEST] STORE",
            listOf(expense, overlap),
        ))

        assertTrue(result.reason.contains("More than one"))
    }

    @Test
    fun failedNotificationsCannotUseTemplates() {
        assertNull(parser.parse("[TEST] Payment failed. Paid PHP 125.00 to [TEST] STORE", listOf(expense)))
    }

    @Test
    fun unsupportedPrecisionIsNotRounded() {
        assertNull(parser.parse("[TEST] Paid PHP 125.003 to [TEST] STORE", listOf(expense)))
    }

    @Test
    fun amountOnlyTemplatesAreRejected() {
        assertNull(parser.parse("125.00", listOf(expense.copy(pattern = "{amount}"))))
    }
}
