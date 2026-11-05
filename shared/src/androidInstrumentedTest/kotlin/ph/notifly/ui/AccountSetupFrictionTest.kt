package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import android.graphics.Bitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.model.CatalogAccount
import ph.notifly.domain.model.CatalogApp
import ph.notifly.ui.theme.NotiflyTheme
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class AccountSetupFrictionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longNameControlsAndExistingAccountPickerRemainReachableAtNarrowWidth() {
        val packageName = "ph.test.accountsetup"
        val accountName = "Wallet for international travel and monthly household expenses"
        val existingName = "Existing primary travel wallet"
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val existingId = kotlinx.coroutines.runBlocking {
            ledger.saveAccount(Account(name = existingName, type = AccountType.WALLET))
        }
        val app = CatalogApp(packageName, "A very long bank and wallet provider label", listOf(
            CatalogAccount(AccountType.WALLET, accountName)))
        val allowed = object : AllowListRepository by DemoAllowList() {
            override fun observeInstalled() = flowOf(listOf(AllowedApp(packageName, "[TEST] Provider", "Wallet", true, finance = true)))
        }
        val model = AccountSetupModel(StaticAppCatalog(listOf(app)), ledger, allowed, setOf(packageName))
        model.linkExisting(app, app.accounts.single(), existingId)

        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme {
                    Box(Modifier.width(320.dp).height(700.dp)) { AccountSetupScreen(model, {}) }
                }
            }
        }
        try {
            compose.waitUntil { model.state.value.loaded }
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Skip this account"))
            compose.onNodeWithText("Selected: Link $existingName").assertIsDisplayed()
            compose.onNodeWithText("Link existing account").assertIsDisplayed()
            compose.onNodeWithText("New account name: $accountName").assertIsDisplayed()
            compose.onNodeWithText("Create new account").assertIsDisplayed()
            compose.onNodeWithText("Skip this account").assertIsDisplayed()
            assertTrue(compose.onNodeWithText("Create new account").fetchSemanticsNode().boundsInRoot.width > 0f)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val output = File(context.getExternalFilesDir(null), "friction-evidence/account-setup.png")
            output.parentFile!!.mkdirs()
            output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            model.viewModelScope.cancel()
        }
    }
}
