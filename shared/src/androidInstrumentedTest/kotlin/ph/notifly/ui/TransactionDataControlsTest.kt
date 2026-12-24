package ph.notifly.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import org.junit.Before
import org.koin.core.context.stopKoin
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionType
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class TransactionDataControlsTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()

    private fun screenshot(context: Context, name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun exportedFileCanBeImportedAfterConfirmationAndDemoDisablesActions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "transaction-roundtrip.csv")
        val actions = mutableListOf<String>()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                input: I, options: ActivityOptionsCompat?) {
                actions.add(contract.createIntent(context, input).action!!)
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val source = DemoTransactions()
        runBlocking {
            val base = source.observeAll().first().first()
            source.upsert(base.copy(id = 0, title = "[TEST] To Maya", type = TransactionType.TRANSFER,
                category = "Transfer", amountMinor = 500, accountId = 1, toAccountId = 2, sourceApp = null))
            source.upsert(base.copy(id = 0, title = "[TEST] From Maya", type = TransactionType.TRANSFER,
                category = "Transfer", amountMinor = 600, accountId = 2, toAccountId = 1, sourceApp = null))
        }
        val ledger = DemoLedger(source)
        var importPage by mutableStateOf(false)
        var repository by mutableStateOf<TransactionRepository>(source)
        var demo by mutableStateOf(false)
        var dark by mutableStateOf(false)
        val messages = mutableListOf<String>()
        val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flowOf(androidx.datastore.preferences.core.emptyPreferences())
            override suspend fun updateData(transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(androidx.datastore.preferences.core.emptyPreferences())
        }
        val preferences = ph.notifly.data.local.AppPreferences(store)
        compose.setContent {
            org.koin.compose.KoinApplication(application = { modules(org.koin.dsl.module { single { preferences } }) }) {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.3f else 1f)) {
                    NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                        if (importPage) {
                            val model = viewModel { TransactionImportModel(repository, ledger) }
                            ImportDestination(model, remember { SnackbarHostState() }, demo, onReview = { importPage = false }) { importPage = false }
                        } else Column {
                            TransactionDataControls(repository, demo, ledger, onImport = { importPage = true }) { messages.add(it) }
                        }
                    }
                }
            }
            }
        }
        try {
            screenshot(context, "import-export-ready.png")
            compose.onNodeWithText("Export transactions").performClick()
            compose.waitUntil(10_000) { messages.contains("Transactions exported as readable CSV. Keep the file private.") }
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, actions.last())
            assertEquals(4, TransactionCsv.decode(file.readText()).size)
            file.writeText(file.readText().replace("GCash wallet", "[TEST] Old wallet").replace("Maya wallet", "[TEST] Old savings"))
            val destination = DemoTransactions(emptyList())
            val importer = object : TransactionRepository by destination {
                override suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit): Int =
                    destination.importTransactions(transactions) { row -> onProgress(row); delay(500) }
                override suspend fun importBatch(rows: List<Transaction>, enrich: Map<Long, List<ph.notifly.domain.model.NotificationIdentifier>>, tags: List<List<String>>, onProgress: suspend (Int) -> Unit) =
                    ph.notifly.domain.repository.ImportOutcome(0, importTransactions(rows, onProgress), 0)
            }
            val initial = runBlocking { destination.observeAll().first() }
            compose.runOnIdle { repository = importer }
            compose.onNodeWithText("Import transactions").performClick()
            compose.onNodeWithText("Choose file").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Preview import").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("4 transactions · 0 / 2 accounts assigned").assertExists()
            compose.onNodeWithText("Preview import").assertIsNotEnabled()
            compose.onNodeWithText("[TEST] Old savings · wallet").performClick()
            compose.onNodeWithText("Maya wallet").performClick()
            compose.onNodeWithText("[TEST] Old wallet · wallet").performClick()
            compose.onNodeWithText("GCash wallet").performClick()
            compose.onNodeWithText("4 transactions · 2 / 2 accounts assigned").assertExists()
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, actions.last())
            screenshot(context, "import-light.png")
            compose.runOnIdle { dark = true }
            screenshot(context, "import-export-review.png")
            assertEquals(initial, runBlocking { destination.observeAll().first() })
            compose.onNodeWithText("Preview import").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Import 4 transactions").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Import 4 transactions").performClick()
            compose.onNodeWithText("Importing transactions").assertExists()
            screenshot(context, "import-progress.png")
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Cancel import?").assertExists()
            screenshot(context, "import-cancel.png")
            compose.onNodeWithText("Keep importing").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Import complete").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("4 / 4 rows processed").assertExists()
            compose.onNodeWithText("4 transactions imported for review. 0 rows skipped.").assertExists()
            screenshot(context, "import-complete.png")
            val imported = runBlocking { destination.observeAll().first() }.filter { it.id !in initial.map { row -> row.id } }
            assertEquals(4, imported.size)
            assertTrue(imported.all { it.status == if (it.type == ph.notifly.domain.model.TransactionType.TRANSFER) TransactionStatus.CONFIRMED else TransactionStatus.NEEDS_REVIEW })
            assertEquals(initial.filter { it.status == TransactionStatus.CONFIRMED }.sumOf {
                when (it.type) { ph.notifly.domain.model.TransactionType.INCOME -> it.amountMinor
                    ph.notifly.domain.model.TransactionType.EXPENSE -> -it.amountMinor
                    ph.notifly.domain.model.TransactionType.TRANSFER -> 0L }
            }, runBlocking { destination.observeConfirmedNetMinor().first() })
            compose.onNodeWithText("Review transactions").performClick()
            compose.runOnIdle { demo = true }
            compose.onNodeWithText("Import transactions").assertHasNoClickAction()
            compose.onNodeWithText("Export transactions").assertHasNoClickAction()
        } finally { file.delete() }
    }
}
