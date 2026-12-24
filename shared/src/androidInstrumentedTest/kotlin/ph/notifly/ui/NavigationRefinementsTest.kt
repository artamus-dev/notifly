package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.*
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.*
import notifly.shared.generated.resources.*

@RunWith(AndroidJUnit4::class)
class NavigationRefinementsTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()

    @Test fun floatingTabsKeepTouchTargetsAndSelectionAtLargeText() {
        val items = listOf(
            Triple("home", "Home", Res.drawable.symbol_home to Res.drawable.symbol_home_filled),
            Triple("insights", "Stats", Res.drawable.symbol_insert_chart to Res.drawable.symbol_insert_chart_filled),
            Triple("transactions", "Transactions", Res.drawable.symbol_receipt_long to Res.drawable.symbol_receipt_long_filled),
            Triple("bills", "Bills", Res.drawable.symbol_event_upcoming to Res.drawable.symbol_event_upcoming_filled),
            Triple("debts", "Debts", Res.drawable.symbol_handshake to Res.drawable.symbol_handshake_filled),
        )
        var route by mutableStateOf("home")
        var animations by mutableStateOf(true)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NotiflyTheme {
                    Box(Modifier.width(320.dp)) {
                        FloatingNavigationBar(items, route, animations, { route = it })
                    }
                }
            }
        }
        items.forEach { (_, label, _) ->
            compose.onNodeWithContentDescription(label).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp).performTouchInput { click() }.assertIsSelected()
        }
        compose.runOnIdle { animations = false }
        compose.onNodeWithContentDescription("Transactions").performTouchInput { click() }.assertIsSelected()
        compose.onNodeWithContentDescription("Debts").assertIsNotSelected()
    }

    @Test fun themeChoicesStayOnOneRowAndBecomeRadioRowsAtLargeText() {
        var large by mutableStateOf(false)
        var selected by mutableStateOf(ThemeMode.SYSTEM)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(if (large) 2f else 1f)) {
                NotiflyTheme {
                    Box(Modifier.width(if (large) 280.dp else 360.dp)) { ThemeModeChoices(selected) { selected = it } }
                }
            }
        }
        val normal = listOf("System", "Light", "Dark").map {
            compose.onNode(hasClickAction() and hasAnyDescendant(hasText(it)), useUnmergedTree = true)
                .assertWidthIsAtLeast(48.dp).assertTouchHeightIsEqualTo(48.dp).fetchSemanticsNode().boundsInRoot
        }
        Assert.assertEquals(normal[0].top, normal[1].top, 2f)
        Assert.assertEquals(normal[1].top, normal[2].top, 2f)
        compose.runOnIdle { large = true }
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onAllNodes(radio).assertCountEquals(3)
        val rows = listOf("System", "Light", "Dark").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        Assert.assertTrue(rows[0].top < rows[1].top && rows[1].top < rows[2].top)
        compose.onNodeWithText("Dark").assertIsDisplayed().performClick()
        compose.runOnIdle { Assert.assertEquals(ThemeMode.DARK, selected) }
    }

    @Test fun reminderDialogSavesEachChoiceAndCancelPreservesIt() {
        var days by mutableStateOf<Int?>(null)
        var requests = 0
        compose.setContent { NotiflyTheme { BillReminderRow(days, false, { requests++ }) { days = it } } }
        listOf("On the day" to 0, "1 day before" to 1, "3 days before" to 3, "Off" to null).forEach { (label, value) ->
            compose.onNodeWithText("Bill, debt and card reminders").performClick()
            compose.onNodeWithText(label).performClick()
            compose.runOnIdle { Assert.assertEquals(value, days) }
            compose.onNodeWithText("Cancel").assertDoesNotExist()
        }
        compose.runOnIdle { Assert.assertEquals(3, requests) }
        compose.onNodeWithText("Bill, debt and card reminders").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { Assert.assertNull(days) }
        compose.onNodeWithText("Bill, debt and card reminders").performClick()
        compose.onNodeWithText("1 day before").performClick()
        compose.onNodeWithText("1 day before · Notifications blocked").assertExists()
    }

    @Test fun logExportIsHiddenInReleasePresentation() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        val model = LogModel(DemoCaptures(), preferences)
        var debug by mutableStateOf(false)
        compose.setContent {
            KoinApplication(application = { modules(module { single { preferences } }) }) {
                NotiflyTheme { LogScreen(model, isDebugBuild = debug) }
            }
        }
        compose.waitUntil { model.state.value.captures.isNotEmpty() }
        compose.onNodeWithContentDescription("Export CSV").assertDoesNotExist()
        compose.runOnIdle { debug = true }
        compose.onNodeWithContentDescription("Export CSV").assertExists()
    }

    @Test fun feedbackSitsAboveStickySave() {
        val snackbar = SnackbarHostState()
        compose.setContent {
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalAppSnackbar provides snackbar) {
                NotiflyTheme {
                    StickyActionScaffold(actions = {
                        Button(onClick = { scope.launch { snackbar.showSnackbar("Saved") } }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Save") }
                    }) { modifier -> Box(modifier) }
                }
            }
        }
        compose.onNodeWithText("Save").assertIsDisplayed().performClick()
        compose.onNodeWithText("Saved").assertIsDisplayed()
        val message = compose.onNodeWithText("Saved").fetchSemanticsNode().boundsInRoot
        val save = compose.onNodeWithText("Save").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(message.bottom < save.top)
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Test fun scaffoldPaneFocusDoesNotFocusFirstFieldInTouchMode() {
        // Earlier tests that press keys leave the device in keyboard mode.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            NotiflyTheme {
                val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                ListDetailPaneScaffold(directive,
                    calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
                        ThreePaneScaffoldDestinationItem<Nothing>(ListDetailPaneScaffoldRole.List)),
                    listPane = { TouchSafePane { TextField("", {}, Modifier.testTag("search")) } },
                    detailPane = { TouchSafePane {} })
            }
        }
        compose.runOnIdle { Assume.assumeTrue(input.inputMode == InputMode.Touch) }
        compose.onNodeWithTag("search").assertIsNotFocused()
    }
}
