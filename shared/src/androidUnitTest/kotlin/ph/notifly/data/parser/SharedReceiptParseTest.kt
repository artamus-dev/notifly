package ph.notifly.data.parser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import ph.notifly.domain.source.AndroidSharedImageSource
import ph.notifly.domain.source.parseShared

/** Synthetic [TEST] receipt rows, one per known layout, as OcrRows would rebuild them. No real data. */
@RunWith(RobolectricTestRunner::class)
class SharedReceiptParseTest {
    private val parser = ModelNotificationParser(ApplicationProvider.getApplicationContext<Context>(), NotificationParser())
    private fun parse(label: String, text: String) = parseShared(ReceiptParser(), parser, label, text, emptyList())

    private val receipts = mapOf(
        "BPI" to ("BPI" to "[TEST] Transfer successful\nAmount PHP 150.00\nFrom account ending 1234\nRef No. TEST000001"),
        "GCash" to ("GCash" to "[TEST] Express Send\nSent PHP 150.00 to [TEST] Merchant\nRef No. TEST000002"),
        "Maya" to ("Maya" to "[TEST] You paid PHP 150.00 to [TEST] Merchant\nRef No. TEST000003"),
        "MariBank" to ("MariBank" to "[TEST] Transfer complete\nAmount PHP 150.00\nRef No. TEST000004"),
        "UnionBank" to ("" to "[TEST] Fund transfer\nAmount PHP 150.00\nReference No. TEST000005"),
    )

    @Test fun parsedAmountIsAlwaysTheOneOnTheReceipt() {
        for ((layout, input) in receipts) {
            val outcome = parse(input.first, input.second)
            if (outcome is ParseOutcome.Parsed) assertEquals(15_000L, outcome.draft.amountMinor, layout)
            else assertIs<ParseOutcome.Unrecognized>(outcome, layout)
        }
    }

    @Test fun parsedCount() {
        val parsed = receipts.count { (_, input) -> parse(input.first, input.second) is ParseOutcome.Parsed }
        assertEquals(EXPECTED_PARSED, parsed)
    }


    @Test fun oversizedTextIsUnrecognizedBeforeEitherParser() {
        assertIs<ParseOutcome.Unrecognized>(parse("", "[TEST] Paid\nAmount PHP 150.00\n" + "x".repeat(4100)))
    }

    @Test fun loanStatementsNeverFallThroughAsPaymentTransactions() {
        assertIs<ParseOutcome.Unrecognized>(parse("GCash", "[TEST] GLoan\nLoan Due on November 10, 2030\nTotal Amount Due PHP 65.55\nPay Loan"))
    }

    @Test fun aSuccessfulLoanPaymentReceiptStillCreatesATransactionDraft() {
        val result = parse("GCash", "[TEST] Paid successfully\nAmount PHP 150.00\nLoan account TEST00001\nRef No. TEST000902")
        assertEquals(15_000L, assertIs<ParseOutcome.Parsed>(result).draft.amountMinor)
    }

    @Test fun referenceNeedsADigit() {
        assertEquals("TEST000001", AndroidSharedImageSource.REFERENCE.find("Ref No. TEST000001")?.groupValues?.get(1))
        assertNull(AndroidSharedImageSource.REFERENCE.find("Reference number will follow by SMS"))
    }

    // Measured with ReceiptParser in front of the rules-only parser (the private model is absent here). Rules-only was 2 of 5.
    private companion object { const val EXPECTED_PARSED = 5 }
}
