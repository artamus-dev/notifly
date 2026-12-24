package ph.notifly.ui

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class BugReportUiTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()
    private var database: ph.notifly.data.local.AppDatabase? = null
    @After fun clearContent() { FoldableTestActivity.content = {}; database?.close() }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun resizingKeepsLongDraftAndMovesSendToShortHeightTopBar() {
        var size by mutableStateOf(DpSize(1000.dp, 800.dp))
        val model = BugReportModel(ErrorReporter.None, androidx.lifecycle.SavedStateHandle())
        val slot = DestinationActionSlot()
        FoldableTestActivity.content = {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                ph.notifly.ui.theme.NotiflyTheme {
                    CompositionLocalProvider(LocalDestinationActionSlot provides slot) {
                        Scaffold(topBar = { TopAppBar(title = { Text("Report a bug") },
                            actions = { slot.action?.invoke(this) }) }) { padding ->
                            Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
                                BugReportScreen(model, available = true, enabled = true, onBack = {})
                            }
                        }
                    }
                }
            }
        }
        val description = "[TEST] A long report with reproducible steps.\n".repeat(30)
        compose.onNode(hasSetTextAction()).performTextReplacement(description)
        listOf(DpSize(360.dp, 800.dp), DpSize(1000.dp, 800.dp), DpSize(700.dp, 300.dp)).forEach { viewport ->
            compose.runOnIdle { size = viewport }
            compose.onNode(hasSetTextAction()).assertTextContains(description)
            compose.onNodeWithText("Send report").assertIsDisplayed().assertIsEnabled()
        }
        compose.runOnIdle { Assert.assertNotNull(slot.action) }
        compose.onNodeWithText("Send report").performClick()
        compose.onNodeWithText("Could not queue your report.", substring = true).assertExists()
        compose.runOnIdle { Assert.assertEquals(description, model.description) }
    }

    @Test fun settingsOpensNativeFormRestoresDraftAndRetriesWithoutLosingText() {
        compose.activityRule.scenario.onActivity { it.actionBar?.hide() }
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        runBlocking { preferences.completeOnboarding(); preferences.setCrashReporting(true); preferences.setThemeMode(ThemeMode.LIGHT) }
        val data = DemoDataModel.Data(123)
        val db = androidx.room.Room.inMemoryDatabaseBuilder<ph.notifly.data.local.AppDatabase>(
            androidx.test.core.app.ApplicationProvider.getApplicationContext())
            .setDriver(androidx.sqlite.driver.AndroidSQLiteDriver()).build()
        database = db
        var accepts = false
        val reports = mutableListOf<String>()
        val reporter = object : ErrorReporter {
            override fun report(throwable: Throwable, site: ErrorSite) = Unit
            override suspend fun reportBug(comments: String): Boolean { reports += comments; return accepts }
        }
        val dependencies = module {
            single { preferences }
            single { db }
            single { ph.notifly.data.local.ScheduledBackupRunner(androidx.test.core.app.ApplicationProvider.getApplicationContext(), db, preferences) }
            single<ErrorReporter> { reporter }
            single<ph.notifly.domain.source.TransactionSource> {
                object : ph.notifly.domain.source.TransactionSource {
                    override val connection = MutableStateFlow("Connected")
                    override val id = "[TEST]"
                    override fun isAvailable() = true
                    override fun observe() = kotlinx.coroutines.flow.emptyFlow<ph.notifly.domain.model.RawCapture>()
                    override suspend fun capture(event: ph.notifly.domain.source.NotificationEvent) = Unit
                }
            }
            single<TransactionRepository> { data.transactions }
            single<AllowListRepository> { data.apps }
            single<LedgerRepository> { data.ledger }
            single<GoalRepository> { data.goals }
            single<ph.notifly.domain.repository.PlannerRepository> { data.planner }
            single<CaptureRepository> { data.captures }
            single<BillRepository> { data.bills }
            single<DebtRepository> { data.debts }
            single<AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<ph.notifly.domain.repository.MerchantRuleRepository> { DemoMerchantRules() }
            single<ph.notifly.domain.repository.NotificationTemplateRepository> { DemoNotificationTemplates() }
            single<ph.notifly.domain.repository.CardStatementRepository> { DemoCardStatements() }
            single<ph.notifly.domain.repository.SpendableRepository> { DemoSpendable() }
            single<ph.notifly.domain.repository.ReconciliationRepository> {
                ph.notifly.data.repository.ReconciliationRepositoryImpl(db.reconciliationDao())
            }
            // Not started: no queue observer or sync job; AppBackup needs the Android type.
            single<ph.notifly.domain.repository.ServerSync> {
                ph.notifly.data.local.AndroidServerSync(androidx.test.core.app.ApplicationProvider.getApplicationContext(), db)
            }
        }
        FoldableTestActivity.content = {
            KoinApplication(application = { modules(dependencies) }) {
                NotiflyApp(demo = true, animationsEnabled = false, crashReportingAvailable = true)
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Settings").onFirst().performClick()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Report a bug"))
        compose.onNodeWithText("Report a bug").performClick()
        compose.onNodeWithText("What happened? (required)").assertExists()
        compose.onNodeWithText("Send report").assertIsEnabled()
        capture("light")
        runBlocking { preferences.setThemeMode(ThemeMode.DARK) }
        compose.waitForIdle()
        capture("dark")
        compose.onNodeWithText("Send report").performClick()
        compose.onNodeWithText("Describe the problem before sending.").assertExists()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("[TEST] Settings opens a blank screen")
        compose.activityRule.scenario.recreate()
        compose.onNode(hasSetTextAction()).assertTextContains("[TEST] Settings opens a blank screen")
        compose.onNodeWithText("Send report").performClick()
        compose.onNodeWithText("Could not queue your report.", substring = true).assertExists()
        compose.onNode(hasSetTextAction()).assertTextContains("[TEST] Settings opens a blank screen")
        compose.runOnIdle { accepts = true }
        compose.onNodeWithText("Send report").performClick()
        compose.onNodeWithText("Report queued").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.runOnIdle { Assert.assertEquals(2, reports.size) }
    }

    private fun capture(theme: String) {
        val args = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        val run = args.getString("evidenceRunId") ?: "manual"
        require(run.matches(Regex("[A-Za-z0-9_-]+")))
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = java.io.File(context.getExternalFilesDir(null), "evidence/$run").apply { mkdirs() }
        java.io.File(directory, "bug-report-$theme.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
