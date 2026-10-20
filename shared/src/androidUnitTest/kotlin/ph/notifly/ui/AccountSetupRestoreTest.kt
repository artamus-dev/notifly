package ph.notifly.ui

import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.FakeAllowListRepository
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AccountSetupRestoreTest {
    private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle {
        val bundle = savedStateProvider().saveState()
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            parcel.setDataPosition(0)
            return SavedStateHandle.createHandle(parcel.readBundle(Bundle::class.java.classLoader), null)
        } finally { parcel.recycle() }
    }

    @Test fun uncheckedChoicesSurviveProcessRecreation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val ledger = DemoLedger(DemoTransactions(emptyList()))
            ledger.observeAccounts().value = emptyList()
            val allowed = FakeAllowListRepository().apply {
                seed(AllowedApp("ph.test.bank", "Test Bank", "Bank", listening = true, finance = true))
            }
            val catalog = StaticAppCatalog(listOf(CatalogApp("ph.test.bank", "Test Bank", listOf(
                CatalogAccount(AccountType.WALLET, "Wallet"),
                CatalogAccount(AccountType.BANK, "Savings"),
            ))))
            val saved = SavedStateHandle()
            val first = AccountSetupModel(catalog, ledger, allowed, setOf("ph.test.bank"), saved)
            val collect = launch { first.state.collect {} }
            runCurrent()
            first.toggle(first.state.value.groups.single().app, first.state.value.groups.single().rows.first().account)
            runCurrent()

            val restored = AccountSetupModel(catalog, ledger, allowed, setOf("ph.test.bank"), saved.afterProcessDeath())
            val restoredCollect = launch { restored.state.collect {} }
            runCurrent()
            assertEquals(listOf(false, true), restored.state.value.groups.single().rows.map { it.checked })
            restored.create {}
            runCurrent()
            assertEquals(listOf("Savings"), ledger.observeAccounts().value.map { it.name })
            restoredCollect.cancel()
            collect.cancel(); first.viewModelScope.cancel(); restored.viewModelScope.cancel(); runCurrent()
        } finally { Dispatchers.resetMain() }
    }
}
