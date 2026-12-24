package ph.notifly.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class TelemetryRowTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()

    @Test fun textOpensDetailsWhileOnlyTheSwitchToggles() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        runBlocking { preferences.setThemeMode(ThemeMode.LIGHT) }
        val model = SettingsModel(preferences)
        val source = object : ph.notifly.domain.source.TransactionSource {
            override val connection = MutableStateFlow("Connected")
            override val id = "[TEST]"
            override fun isAvailable() = true
            override fun observe() = kotlinx.coroutines.flow.emptyFlow<ph.notifly.domain.model.RawCapture>()
            override suspend fun capture(event: ph.notifly.domain.source.NotificationEvent) = Unit
        }
        val opened = mutableListOf<String>()
        val uriHandler = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        compose.setContent {
            KoinApplication(application = { modules(module { single<ph.notifly.domain.source.TransactionSource> { source } }) }) {
                val state by model.state.collectAsState()
                NotiflyTheme(state.palette, state.themeMode) {
                    CompositionLocalProvider(LocalUriHandler provides uriHandler) { SettingsScreen(model, permissionAvailable = true, requestPermission = {}, versionName = "0.0.0",
                        isDebugBuild = false, crashReportingAvailable = true) }
                }
            }
        }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Send usage statistics"))

        compose.onNodeWithText("Send crash reports").performClick()
        compose.onNodeWithText("Sends error types, stack traces", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Data Protection Officer", substring = true).assertExists()
        compose.onNode(hasText("Privacy policy") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("https://notifly.bsumatra.dev/privacy"), opened)
        capture("telemetry-dialog-light", compose.onNode(isDialog()))
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Sends error types, stack traces", substring = true).assertDoesNotExist()
        assertFalse(runBlocking { preferences.crashReporting.first() })

        compose.onNodeWithContentDescription("Send crash reports").assertIsOff().performClick()
        compose.onNodeWithContentDescription("Send crash reports").assertIsOn()
        compose.onNodeWithText("Sends error types, stack traces", substring = true).assertDoesNotExist()
        compose.waitUntil { runBlocking { preferences.crashReporting.first() } }
        assertFalse(runBlocking { preferences.usageStatistics.first() })

        compose.onNodeWithText("Send usage statistics").performClick()
        compose.onNodeWithText("Sends capture and review counts", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithContentDescription("Send usage statistics").performClick().assertIsOn()
        compose.waitUntil { runBlocking { preferences.usageStatistics.first() } }
        assertTrue(runBlocking { preferences.crashReporting.first() })
        capture("telemetry-rows-light")
        runBlocking { preferences.setThemeMode(ThemeMode.DARK) }
        compose.waitForIdle()
        capture("telemetry-rows-dark")
    }

    private fun capture(name: String, node: SemanticsNodeInteraction = compose.onAllNodes(isRoot()).onFirst()) {
        val run = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(run.matches(Regex("[A-Za-z0-9_-]+")))
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = java.io.File(context.getExternalFilesDir(null), "evidence/$run").apply { mkdirs() }
        java.io.File(directory, "$name.png").outputStream().use {
            check(node.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
