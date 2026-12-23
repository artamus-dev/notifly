package ph.notifly.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import org.junit.Assert.assertEquals

@RunWith(AndroidJUnit4::class)
class NotificationSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fullSettingsShowsNotificationsAtLargeTextInBothThemes() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val prefs = AppPreferences(store)
        runBlocking { prefs.setBudgetAlerts(true); prefs.setWeeklySummary(true) }
        val model = SettingsModel(prefs)
        var dark by mutableStateOf(false)
        val source = object : ph.notifly.domain.source.TransactionSource {
            override val id = "test"
            override val connection = MutableStateFlow("Connected")
            override fun isAvailable() = true
            override fun observe() = kotlinx.coroutines.flow.emptyFlow<ph.notifly.domain.model.RawCapture>()
            override suspend fun capture(event: ph.notifly.domain.source.NotificationEvent) = Unit
        }
        val dependencies = org.koin.dsl.module { single<ph.notifly.domain.source.TransactionSource> { source } }
        val fixture = org.koin.dsl.koinApplication { modules(dependencies) }
        compose.setContent {
            DisposableEffect(fixture) { onDispose { fixture.close() } }
            org.koin.compose.KoinIsolatedContext(fixture) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.5f)) {
                    NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                            NotificationSettingsScreen(model, true, {}, {})
                        }
                    }
                }
            }
        }
        listOf(false, true).forEach { mode ->
            compose.runOnIdle { dark = mode }
            listOf("Review reminders", "Capture alerts", "Capture notifications", "Budget alerts", "Budget threshold", "Weekly summary",
                "Summary day", "Daily notification time", "Android notification settings").forEach { title ->
                compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(title))
                compose.onNodeWithText(title).assertIsDisplayed()
                if (title == "Review reminders" || title == "Daily notification time") {
                    val runId = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
                    require(runId.matches(Regex("[A-Za-z0-9_-]+")))
                    val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
                    val directory = java.io.File(context.getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
                    val theme = if (mode) "dark" else "light"
                    val section = if (title == "Review reminders") "types" else "schedule"
                    java.io.File(directory, "notifications-$theme-$section.png").outputStream().use {
                        check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
        }
    }

    @Test fun independentTogglesThresholdDayAndTimePersist() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val prefs = AppPreferences(store)
        val model = SettingsModel(prefs)
        var permissionRequests = 0
        compose.setContent {
            val state by model.state.collectAsState()
            NotiflyTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SettingsGroup {
                        NotificationSettingsRows(state.notifications, false, { permissionRequests++ },
                            model::reviewReminders, model::goalReminders, model::captureAlerts, model::captureActions, model::budgetAlerts, model::weeklySummary, model::backupReminders,
                            model::notificationTime, model::budgetAlertPercent, model::summaryDay, model::logExpiryReminders)
                    }
                }
            }
        }
        listOf("Review reminders", "Capture alerts", "Capture notifications", "Budget alerts", "Weekly summary").forEach { title ->
            compose.onNodeWithText(title).performScrollTo().assertIsOff().performClick().assertIsOn()
        }
        compose.waitUntil { model.state.value.notifications.let { it.reviewReminders && it.captureAlerts && it.budgetAlerts && it.weeklySummary } }
        compose.onNodeWithText("Budget threshold").performScrollTo().performClick()
        compose.onNodeWithText("90%").performClick()
        compose.waitUntil { model.state.value.notifications.budgetPercent == 90 }
        compose.onNodeWithText("Summary day").performScrollTo().performClick()
        compose.onNodeWithText("Friday").performClick()
        compose.waitUntil { model.state.value.notifications.summaryDay == 5 }
        compose.onNodeWithText("Daily notification time").performScrollTo().performClick()
        val is24Hour = android.text.format.DateFormat.is24HourFormat(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext)
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(if (is24Hour) "20" else "8")
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("15")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil { model.state.value.notifications.minuteOfDay == 1215 }
        compose.onNodeWithText("Review reminders").performScrollTo().performClick().assertIsOff()
        compose.waitUntil { !model.state.value.notifications.reviewReminders }
        runBlocking {
            val saved = AppPreferences(store).notificationSettings.first()
            assertEquals(ph.notifly.domain.model.NotificationSettings(false, true, true, true, 1215, 90, 5, captureActions = true), saved)
        }
        compose.runOnIdle { assertEquals(5, permissionRequests) }
    }
}
