package ph.notifly.ui

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock
import kotlinx.datetime.toLocalDateTime
import androidx.compose.ui.platform.testTag

@RunWith(AndroidJUnit4::class)
class RowSemanticsTest {
    @get:Rule val compose = createComposeRule()

    private fun row(status: TransactionStatus) = Transaction(id = 7, title = "[TEST] Lazada refund", amountMinor = 83702,
        type = TransactionType.INCOME, status = status, category = "Refund", occurredAt = Clock.System.now(),
        sourceApp = null, captureId = null, accountId = 1)

    private fun readout(): String {
        val node = compose.onNodeWithTag("row").fetchSemanticsNode()
        val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
        Assert.assertEquals("Merged children must not repeat the description", "", text)
        return node.config[SemanticsProperties.ContentDescription].joinToString()
    }

    @Test fun rowReadsOnceInOrderWithStatus() {
        var status by mutableStateOf(TransactionStatus.CONFIRMED)
        var hidden by mutableStateOf(false)
        compose.setContent {
            NotiflyTheme {
                TransactionRow(row(status), emptyMap(), {}, confirm = {}, accountNames = mapOf(1L to "GCash wallet"),
                    hideAmount = hidden, modifier = androidx.compose.ui.Modifier.testTag("row"))
            }
        }
        val date = shortDate(Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date)
        Assert.assertEquals("[TEST] Lazada refund, ₱837.02 income, GCash wallet, Refund, $date, Confirmed", readout())
        hidden = true
        compose.waitForIdle()
        Assert.assertEquals("[TEST] Lazada refund, Amount hidden, GCash wallet, Refund, $date, Confirmed", readout())
        status = TransactionStatus.NEEDS_REVIEW
        compose.waitForIdle()
        Assert.assertTrue(readout().endsWith("Needs review"))
        // The confirm button stays its own focus stop.
        compose.onNodeWithContentDescription("Confirm [TEST] Lazada refund").assertHasClickAction()
    }
}
