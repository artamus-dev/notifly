package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.days
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class PaymentHistoryControlsTest {
    @get:Rule val compose = createComposeRule()

    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun debtHistorySearchFindsOldExpenseByPlainAmountAndLeavesItPending() {
        val data = DemoDataModel.Data(489)
        val old = runBlocking {
            val id = data.transactions.upsert(Transaction(title = "[TEST] old debt payment", amountMinor = 12_345,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
                occurredAt = Clock.System.now() - 120.days, sourceApp = null, captureId = null, accountId = 1))
            data.transactions.byId(id)!!
        }
        val model = DebtsModel(data.debts, data.transactions, data.ledger, preferences())
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) {
                val state = model.state.collectAsState().value
                DebtDetailScreen(model, state, 3)
            } } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("Link existing").performClick()
            compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Search all history"))
            compose.onNodeWithText("Search all history").performClick()
            compose.onNodeWithText("Search expenses").assertIsDisplayed()
            compose.onNodeWithText("Search expenses").performTextInput("99999")
            compose.onNodeWithText("No expenses match that search.").assertIsDisplayed()
            compose.onNodeWithText("Search expenses").performTextReplacement("123")
            compose.onNodeWithText("[TEST] old debt payment").assertIsDisplayed()
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().performClick()
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().performClick()
            compose.waitUntil { runBlocking { data.debts.observePayments().first().any { it.transactionId == old.id } } }
            assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { data.transactions.byId(old.id)!!.status })
            assertTrue(compose.onAllNodesWithText("counts once confirmed", substring = true).fetchSemanticsNodes().isNotEmpty())
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun billHistorySearchFindsOldExpenseAndConfirmsOnlyWhenExplicitlyLinked() {
        val data = DemoDataModel.Data(490)
        val old = runBlocking {
            val id = data.transactions.upsert(Transaction(title = "[TEST] old bill payment", amountMinor = 12_345,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
                occurredAt = Clock.System.now() - 120.days, sourceApp = null, captureId = null, accountId = 1))
            data.transactions.byId(id)!!
        }
        val model = BillsModel(data.bills, data.transactions, data.ledger, preferences(), data.debts)
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { BillsScreen(model) } } }
            compose.waitUntil { model.state.value.loaded }
            compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasContentDescription("Mark Meralco paid"))
            compose.onNodeWithContentDescription("Mark Meralco paid").performClick()
            compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Find another transaction"))
            compose.onNodeWithText("Find another transaction").performClick()
            compose.onNodeWithText("Search transactions").assertIsDisplayed()
            compose.onNodeWithText("Search transactions").performTextInput("99999")
            compose.onNodeWithText("No expenses match that search.").assertIsDisplayed()
            compose.onNodeWithText("Search transactions").performTextReplacement("123")
            compose.onNodeWithText("[TEST] old bill payment").assertIsDisplayed()
            assertTrue(compose.onAllNodesWithText("Needs review", substring = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { data.transactions.byId(old.id)!!.status })
            compose.onNodeWithText("Confirm and link").performClick()
            compose.waitUntil { runBlocking { data.transactions.byId(old.id)?.status == TransactionStatus.CONFIRMED } }
            assertTrue(runBlocking { data.bills.observePayments().first().any { it.transactionId == old.id } })
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun billSheetRecordsAPaymentFromTheBillsAccountAndCloses() {
        val data = DemoDataModel.Data(491)
        val model = BillsModel(data.bills, data.transactions, data.ledger, preferences(), data.debts)
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { BillsScreen(model) } } }
            compose.waitUntil { model.state.value.loaded }
            compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasContentDescription("Mark Meralco paid"))
            compose.onNodeWithContentDescription("Mark Meralco paid").performClick()
            compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Record payment"))
            compose.onNodeWithText("Change details").assertExists()
            compose.onNodeWithText("Record payment").performClick()
            compose.waitUntil { runBlocking { data.bills.observePayments().first().any { it.billId == 1L } } }
            val payment = runBlocking { data.bills.observePayments().first().single { it.billId == 1L } }
            val saved = runBlocking { data.transactions.byId(payment.transactionId!!)!! }
            assertEquals(TransactionStatus.CONFIRMED, saved.status)
            assertEquals(241_000L, saved.amountMinor)
            assertEquals(1L, saved.accountId)
            compose.waitUntil { compose.onAllNodesWithText("Record payment").fetchSemanticsNodes().isEmpty() }
        } finally { model.viewModelScope.cancel() }
    }

}
