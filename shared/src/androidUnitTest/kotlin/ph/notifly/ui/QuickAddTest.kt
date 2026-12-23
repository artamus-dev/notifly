package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.ManualEntryFavorite
import ph.notifly.data.repository.MerchantRuleRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class QuickAddTest {
    private class Fixture(val h: LedgerHarness, val food: Category, val shopping: Category) {
        fun row(title: String, account: Long = 2, category: Category = food) = Transaction(title = title, amountMinor = 100,
            type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = category.name, categoryId = category.id,
            occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = account)

        suspend fun editor(saved: SavedStateHandle? = null, rules: MerchantRuleRepositoryImpl? = null): EditorModel {
            val editor = EditorModel(h.transactions, 0, ledger = h.ledger, apps = h.apps, debts = h.debts, savedState = saved,
                rules = rules, computeDispatcher = Dispatchers.Main)
            h.editors += editor
            with(h) { editor.awaitReady() }
            return editor
        }
    }

    /** The title matches history once the ledger lookup has been built, so every assertion waits for the state. */
    private suspend fun EditorModel.await(condition: (EditorState) -> Boolean): EditorState =
        withContext(Dispatchers.Default) { withTimeout(15_000) { state.first(condition) } }

    private fun test(secondAccount: Boolean = true, block: suspend TestScope.(Fixture) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build())
        try {
            h.seed()
            if (secondAccount) h.db.ledgerDao().saveAccount(Account(2, "[TEST] bank", AccountType.BANK))
            val categories = h.ledger.observeCategories().first().filter { it.type == TransactionType.EXPENSE && it.name != "Other" }
            block(Fixture(h, categories[0], categories[1]))
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun fillsFromHistoryRefillsAndClearsWithTheDescription() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        f.h.transactions.upsert(f.row("[TEST] Grab", account = 1, category = f.shopping))
        val editor = f.editor()
        assertNull(editor.state.value.accountId)
        editor.edit(title = " [test] jollibee ")
        var s = editor.await { it.accountId == 2L }
        assertEquals(f.food.name, s.category)
        assertEquals(f.food.id, s.categoryId)
        assertEquals("[test] jollibee", s.filledFrom)
        editor.edit(title = "[TEST] Grab")
        s = editor.await { it.accountId == 1L }
        assertEquals(f.shopping.name, s.category)
        editor.edit(title = "[TEST] Grab car")
        s = editor.await { it.accountId == null }
        assertEquals("Other", s.category)
        assertNull(s.filledFrom)
    }

    @Test fun handPicksAreNeverOverwritten() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val editor = f.editor()
        editor.chooseAccount(1)
        editor.chooseCategory(f.shopping.name)
        editor.edit(title = "[TEST] Jollibee")
        val s = editor.state.value
        assertEquals(1L, s.accountId)
        assertEquals(f.shopping.name, s.category)
        assertNull(s.filledFrom)
    }

    @Test fun rePickingTheFilledAccountKeepsIt() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val editor = f.editor()
        editor.edit(title = "[TEST] Jollibee")
        editor.await { it.accountId == 2L }
        editor.chooseAccount(2)
        editor.edit(title = "[TEST] unknown")
        assertEquals(2L, editor.state.value.accountId)
    }

    @Test fun changingTypeReevaluatesTheFilledFields() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val editor = f.editor()
        editor.edit(title = "[TEST] Jollibee")
        editor.await { it.accountId == 2L }
        editor.edit(type = TransactionType.INCOME)
        assertNull(editor.state.value.accountId)
        assertEquals("Other", editor.state.value.category)
        editor.edit(type = TransactionType.EXPENSE)
        assertEquals(2L, editor.state.value.accountId)
        assertEquals(f.food.name, editor.state.value.category)
    }

    @Test fun aRestoredDraftIsNeverOverwritten() = test { f ->
        val saved = SavedStateHandle()
        val first = f.editor(saved)
        first.edit(title = "[TEST] Jollibee")
        first.chooseAccount(1)
        first.chooseCategory(f.shopping.name)
        first.viewModelScope.cancel()
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        f.h.transactions.upsert(f.row("[TEST] Grab"))
        val restored = f.editor(saved)
        restored.edit(title = "[TEST] Grab")
        assertEquals(1L, restored.state.value.accountId)
        assertEquals(f.shopping.name, restored.state.value.category)
    }

    @Test fun aFavoriteIsNeverOverwritten() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val editor = f.editor()
        editor.applyFavorite(ManualEntryFavorite("1", "[TEST] favorite", "[TEST] Jollibee", 500, TransactionType.EXPENSE,
            f.shopping.name, f.shopping.id, 1, null))
        editor.await { it.title == "[TEST] Jollibee" }
        assertEquals(1L, editor.state.value.accountId)
        assertEquals(f.shopping.name, editor.state.value.category)
    }

    @Test fun aMerchantRuleBeatsHistory() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val rules = MerchantRuleRepositoryImpl(f.h.db.transactionDao(), f.h.db)
        rules.save(MerchantRule(pattern = "test] jollibee", match = MerchantMatch.EXACT, type = TransactionType.EXPENSE,
            categoryId = f.shopping.id, source = MerchantRuleSource.MANUAL))
        val editor = f.editor(rules = rules)
        editor.edit(title = "[TEST] Jollibee")
        val s = editor.await { it.accountId == 2L && it.rule != null }
        assertEquals(f.shopping.name, s.category)
        assertEquals(f.shopping.id, s.rule?.categoryId)
    }

    @Test fun theOnlyAccountIsPreselectedWithoutMakingTheFormDirty() = test(secondAccount = false) { f ->
        val editor = f.editor()
        // The form is ready an instant before its account is filled.
        assertEquals(1L, editor.await { it.accountId != null }.accountId)
        assertFalse(editor.state.value.dirty)
        editor.edit(title = "[TEST] anything")
        editor.edit(title = "")
        assertEquals(1L, editor.state.value.accountId)
        assertFalse(editor.state.value.dirty)
    }

    @Test fun aFilledForeignAccountDrivesTheAmountCurrency() = test { f ->
        f.h.db.ledgerDao().saveAccount(Account(2, "[TEST] yen", AccountType.BANK, currency = "JPY"))
        f.h.transactions.upsert(f.row("[TEST] Ramen").copy(currency = "JPY"))
        val editor = f.editor()
        editor.edit(amount = "12.50", title = "[TEST] Ramen")
        val s = editor.await { it.accountId == 2L }
        assertEquals("JPY", s.currency)
        assertNotNull(s.amountError)
    }

    @Test fun savingStoresTheFilledValuesAndUndoRemovesOnlyThatRow() = test { f ->
        val old = f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val editor = f.editor()
        val events = mutableListOf<UiEvent>()
        val collect = launch(UnconfinedTestDispatcher(testScheduler)) { editor.events.collect { events += it } }
        editor.edit(title = "[TEST] Jollibee", amount = "125")
        editor.await { it.accountId == 2L }
        with(f.h) { editor.saveAndAwait() }
        assertNull(editor.state.value.error)
        val added = f.h.transactions.observeAll().first().single { it.id != old }
        assertEquals(2L, added.accountId)
        assertEquals(f.food.id, added.categoryId)
        assertEquals(12_500L, added.amountMinor)
        withContext(Dispatchers.Default) { withTimeout(15_000) { while (events.size < 2) delay(10) } }
        assertEquals(UiEvent.Navigate("transaction-added"), events[0])
        val message = events[1] as UiEvent.Message
        assertEquals("Transaction saved", message.text)
        assertTrue(message.showText)
        message.onUndo!!.invoke()
        assertEquals(listOf(old), f.h.transactions.observeAll().first().map { it.id })
        collect.cancel()
    }

    @Test fun editingASavedRowNeverRefills() = test { f ->
        f.h.transactions.upsert(f.row("[TEST] Jollibee"))
        val id = f.h.transactions.upsert(f.row("[TEST] Grab", account = 1, category = f.shopping))
        val editor = EditorModel(f.h.transactions, id, ledger = f.h.ledger, apps = f.h.apps, computeDispatcher = Dispatchers.Main,
            startInEditMode = true)
        f.h.editors += editor
        with(f.h) { editor.awaitReady() }
        editor.edit(title = "[TEST] Jollibee")
        assertEquals(1L, editor.state.value.accountId)
        assertEquals(f.shopping.name, editor.state.value.category)
    }
}
