package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class ReadRecoveryUiTest {
    @get:Rule val compose = createComposeRule()
    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun billsRetryInitialAndRefreshFailuresWithoutDiscardingLastData() {
        val demo = DemoTransactions()
        val failure = MutableStateFlow(true)
        val transactions = object : TransactionRepository by demo {
            override fun observeAll() = combine(demo.observeAll(), failure) { rows, failed ->
                check(!failed) { "[TEST] storage fault" }
                rows
            }
        }
        val model = BillsModel(DemoBills(), transactions, DemoLedger(demo), preferences())
        try {
            compose.setContent { NotiflyTheme { BillsScreen(model) } }
            compose.waitUntil { model.readState.value.failed }
            compose.onNodeWithText("Couldn't load this").assertIsDisplayed()
            compose.onNodeWithText("Bills").assertIsDisplayed()
            compose.runOnIdle { failure.value = false }
            compose.onNodeWithText("Try again").performClick()
            compose.waitUntil { model.readState.value.loaded }
            compose.onNodeWithText("Couldn't load this").assertDoesNotExist()
            val before = model.state.value
            compose.runOnIdle { failure.value = true }
            compose.waitUntil { model.readState.value.failed }
            compose.onNodeWithText("Couldn't refresh. What you see may be out of date.").assertIsDisplayed()
            Assert.assertEquals(before, model.state.value)
            compose.runOnIdle { failure.value = false }
            compose.onNodeWithText("Try again").performClick()
            compose.waitUntil { !model.readState.value.failed }
            compose.onNodeWithText("Couldn't refresh. What you see may be out of date.").assertDoesNotExist()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun yearReviewCanBeClosedWhenItsInitialReadFails() {
        val demo = DemoTransactions()
        val transactions = object : TransactionRepository by demo {
            override fun observeAll() = flow<List<ph.notifly.domain.model.Transaction>> { error("[TEST] storage fault") }
        }
        val model = YearModel(transactions, preferences(), null, 2026, DemoLedger(demo))
        var closed = false
        try {
            compose.setContent { NotiflyTheme { YearReviewScreen(model, false, {}, { closed = true }) } }
            compose.waitUntil { model.readState.value.failed }
            compose.onNodeWithText("Couldn't load this").assertIsDisplayed()
            compose.onNodeWithText("Close").performClick()
            compose.runOnIdle { Assert.assertTrue(closed) }
        } finally { model.viewModelScope.cancel() }
    }
}
