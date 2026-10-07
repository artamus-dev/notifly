package ph.notifly.data.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ph.notifly.domain.model.TransactionType

/** Synthetic [TEST] receipts only. */
class ReceiptParserTest {
    private val parser = ReceiptParser()
    private fun parsed(text: String, apps: List<String> = emptyList()) = assertIs<ParseOutcome.Parsed>(parser.parse(text, apps)).let { it.draft to it.reason }

    @Test fun amountRowWithSentWording() {
        val (draft, _) = parsed("[TEST] Sent successfully\nAmount PHP 1,250.50\nTo [TEST] Merchant\nRef No. TEST000001")
        assertEquals(125_050L, draft.amountMinor)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(false, draft.inbound)
        assertEquals("[TEST] Merchant", draft.merchant)
        assertEquals(Confidence.HIGH, draft.directionConfidence)
        assertEquals("PHP 1,250.50", draft.matchedAmount)
    }

    @Test fun receivedIsIncome() {
        val (draft, _) = parsed("[TEST] You received\nAmount: ₱150.00")
        assertEquals(TransactionType.INCOME, draft.type)
        assertEquals(15_000L, draft.amountMinor)
    }

    @Test fun bareNumberNeedsCentavos() {
        assertEquals(15_000L, parsed("[TEST] Payment\nAmount 150.00").first.amountMinor)
        assertNull(parser.parse("[TEST] Payment\nAmount 150"))
    }

    @Test fun transferHeaderAloneIsLowConfidence() {
        val (draft, reason) = parsed("[TEST] Transfer successful\nAmount PHP 150.00")
        assertEquals(Confidence.LOW, draft.directionConfidence)
        assertTrue(reason.contains("check the direction"))
    }

    @Test fun totalOnlyIsTheAmountWithAReason() {
        val (draft, reason) = parsed("[TEST] Paid\nTotal Amount PHP 165.00")
        assertEquals(16_500L, draft.amountMinor)
        assertTrue(reason.contains("fee was not separated"))
    }

    @Test fun amountBeatsTotalAndFeeIsNeverSubtracted() {
        val (draft, reason) = parsed("[TEST] Paid\nAmount PHP 150.00\nFee PHP 15.00\nTotal PHP 165.00")
        assertEquals(15_000L, draft.amountMinor)
        assertEquals(0L, draft.feeMinor) // Expenses carry no fee.
        assertTrue(reason.contains("fee of PHP 15.00"))
    }

    @Test fun transferToOwnAppKeepsTheFee() {
        val (draft, _) = parsed("[TEST] Sent\nAmount PHP 150.00\nTransfer fee PHP 15.00\nTo [TEST] Wallet", listOf("[TEST] Wallet"))
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(1_500L, draft.feeMinor)
    }

    @Test fun twoDifferentAmountsAreLowConfidence() =
        assertEquals(Confidence.LOW, parsed("[TEST] Paid\nAmount PHP 150.00\nAmount PHP 160.00").first.amountConfidence)

    @Test fun failedOrPendingIsUnrecognized() {
        assertIs<ParseOutcome.Unrecognized>(parser.parse("[TEST] Transfer failed\nAmount PHP 150.00"))
        assertIs<ParseOutcome.Unrecognized>(parser.parse("[TEST] Payment pending\nAmount PHP 150.00"))
    }

    @Test fun statementAmountDueIsNotAReceipt() {
        assertNull(parser.parse("[TEST] Statement\nAmount due PHP 150.00\nTotal amount due PHP 150.00"))
    }

    @Test fun foreignCurrencyIsNeverAPesoAmount() {
        assertNull(parser.parse("[TEST] Paid\nAmount USD 15.00")) // Falls through; the notification parser rejects it.
        assertIs<ParseOutcome.Unrecognized>(parser.parse("[TEST] Paid\nAmount USD 15.00\nTotal PHP 800.00"))
    }

    @Test fun noWordingIsUnrecognized() {
        assertIs<ParseOutcome.Unrecognized>(parser.parse("[TEST] Details\nAmount PHP 150.00"))
    }

    @Test fun misreadAmountIsNotRepaired() = assertNull(parser.parse("[TEST] Paid\nAmount PHP 15O.00"))

    @Test fun noLabelledRowFallsThrough() = assertNull(parser.parse("[TEST] You paid PHP 150.00 to [TEST] Merchant"))
}
