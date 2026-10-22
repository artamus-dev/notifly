package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.*
import ph.notifly.data.repository.*
import ph.notifly.data.share.recordLoanPayments
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class LoanPaidPaymentsUiTest {
    @get:Rule val compose = createComposeRule()
    private fun database() = Room.inMemoryDatabaseBuilder<AppDatabase>(InstrumentationRegistry.getInstrumentation().targetContext)
        .setDriver(AndroidSQLiteDriver()).build()
    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun summaryShowsDateAndDuplicateWarningsAndRequiresAnAccountBeforeConfirmation() {
        val db = database()
        val captures = CaptureRepositoryImpl(db.rawCaptureDao())
        val ledger = LedgerRepositoryImpl(db.ledgerDao(), preferences())
        val transactions = TransactionRepositoryImpl(db.transactionDao())
        val now = Clock.System.now()
        val accountId = runBlocking {
            val account = ledger.saveAccount(Account(name = "[TEST] Paying wallet", type = AccountType.WALLET))
            captures.recordLoanPayments(LoanDraft("[TEST] GLoan", paidMinor = 13_110), now, now, TimeZone.UTC, "[TEST] ui-summary", "[TEST] OCR")
            account
        }
        val draftId = runBlocking { ledger.observeDrafts().first().single().id }
        val model = EditorModel(transactions, 0, captures = captures, ledger = ledger,
            apps = AllowListRepositoryImpl(db.allowedAppDao()), draftId = draftId)
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { EditorScreen(model) } } }
            compose.waitUntil { model.state.value.ready }
            compose.onNodeWithText("Aggregate amount paid, not an individual payment.", substring = true).assertExists()
            compose.onNodeWithText("Discard this draft if already recorded.", substring = true).assertExists()
            compose.onNodeWithText("Confirm transaction").performClick()
            compose.waitUntil { model.state.value.accountError != null }
            assertTrue(runBlocking { transactions.observeAll().first().isEmpty() })
            compose.runOnIdle { model.edit(accountId = accountId) }
            compose.onNodeWithText("Confirm transaction").performClick()
            compose.waitUntil { runBlocking { transactions.observeAll().first().isNotEmpty() } }
            val saved = runBlocking { transactions.observeAll().first().single() }
            assertEquals(TransactionStatus.CONFIRMED, saved.status)
            assertEquals(13_110L, saved.amountMinor)
            assertTrue(runBlocking { db.debtDao().observePayments().first().isEmpty() })
        } finally { model.viewModelScope.cancel(); db.close() }
    }

    @Test fun aPaidDraftCanBeDiscardedFromAssignAccountsWithoutAffectingTransactions() {
        val db = database()
        val ledger = LedgerRepositoryImpl(db.ledgerDao(), preferences())
        val now = Clock.System.now()
        runBlocking {
            ledger.initialize()
            CaptureRepositoryImpl(db.rawCaptureDao()).recordLoanPayments(LoanDraft("[TEST] duplicate", paidMinor = 13_110),
                now, now, TimeZone.UTC, "[TEST] ui-discard", "[TEST] OCR")
        }
        val draft = runBlocking { ledger.observeDrafts().first().single() }
        val model = LedgerSettingsModel(ledger, AllowListRepositoryImpl(db.allowedAppDao()))
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { AccountReviewScreen(model) } } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithContentDescription("Discard ${draft.title}").performClick()
            compose.onNodeWithText("Discard draft?").assertExists()
            compose.onNodeWithText("Discard", useUnmergedTree = true).performClick()
            compose.waitUntil { model.state.value.drafts.isEmpty() }
            assertTrue(runBlocking { db.transactionDao().observeAll().first().isEmpty() })
            assertEquals(0L, runBlocking { db.transactionDao().observeConfirmedNetMinor().first() })
        } finally { model.viewModelScope.cancel(); db.close() }
    }
}
