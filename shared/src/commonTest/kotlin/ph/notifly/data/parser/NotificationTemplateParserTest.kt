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
    fun templateDraftsNeverCarryADirectionThatCouldPairThemIntoATransfer() {
        val parsed = assertIs<ParseOutcome.Parsed>(parser.parse("[TEST] Paid PHP 125.00 to [TEST] STORE", listOf(expense)))
        assertNull(parsed.draft.inbound)
        assertEquals(TransactionType.EXPENSE, parsed.draft.type)
    }

    @Test
    fun explicitForeignCurrenciesStayUnrecognized() {
        val foreign = expense.copy(pattern = "[TEST] Purchase SGD {amount}")
        assertNull(parser.parse("[TEST] Purchase SGD 125.00", listOf(foreign)))
        assertNull(parser.parse("[TEST] Purchase JPY 125.00", listOf(foreign.copy(pattern = "[TEST] Purchase JPY {amount}"))))
        assertNull(parser.parse("[TEST] Purchase \u00a5125.00", listOf(foreign.copy(pattern = "[TEST] Purchase \u00a5{amount}"))))
    }

    @Test
    fun scheduledChargesAreCheckedAgainstTheAmountTheTemplateCaptured() {
        val scheduled = expense.copy(pattern = "[TEST] Your account will be debited {amount} tomorrow")
        assertNull(parser.parse("[TEST] Your account will be debited 125 tomorrow", listOf(scheduled)))
    }

    @Test
    fun ownAccountTransfersAndOtherFinanceAppsStayUnrecognized() {
        val own = expense.copy(pattern = "[TEST] Sent {amount} to your own savings")
        assertNull(parser.parse("[TEST] Sent 125.00 to your own savings", listOf(own)))
        val result = assertIs<ParseOutcome.Unrecognized>(parser.parse(
            "[TEST] Paid PHP 125.00 to [TEST] STORE via BDO", listOf(expense.copy(pattern = "[TEST] Paid PHP {amount} to [TEST] STORE via BDO")),
            financeApps = listOf("BDO Digital"),
        ))
        assertTrue(result.reason.contains("another finance app"))
    }

    @Test
    fun fixedTextCannotTakeDigitsOrTheScaleSuffixFromTheAmount() {
        assertNull(parser.parse("[TEST] Purchase 125.00", listOf(expense.copy(pattern = "[TEST] Purchase 1{amount}"))))
        assertNull(parser.parse("[TEST] Paid 5K", listOf(expense.copy(pattern = "[TEST] Paid {amount}K"))))
        assertNull(parser.parse("[TEST] Paid 125.005", listOf(expense.copy(pattern = "[TEST] Paid {amount}5"))))
        val whole = assertIs<ParseOutcome.Parsed>(parser.parse("[TEST] Paid PHP 5K.", listOf(expense.copy(pattern = "[TEST] Paid PHP {amount}."))))
        assertEquals(500_000L, whole.draft.amountMinor)
    }

    @Test
    fun amountOnlyTemplatesAreRejected() {
        assertNull(parser.parse("125.00", listOf(expense.copy(pattern = "{amount}"))))
    }
}
