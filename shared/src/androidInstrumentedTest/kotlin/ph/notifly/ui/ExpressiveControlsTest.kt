package ph.notifly.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.allDrawableResources
import org.jetbrains.compose.resources.painterResource

@RunWith(AndroidJUnit4::class)
class ExpressiveControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyMaterialSymbolLoadsInCompose() {
        val symbols = Res.allDrawableResources.filterKeys { it.startsWith("symbol_") }
        org.junit.Assert.assertTrue(symbols.isNotEmpty())
        compose.setContent {
            NotiflyTheme {
                symbols.values.forEach { androidx.compose.material3.Icon(painterResource(it), null) }
            }
        }
        compose.waitForIdle()
    }

    @Test fun selectedTransactionTogglesOncePerRowClick() {
        val transaction = runBlocking { DemoTransactions().byId(2)!! }
        var selected by mutableStateOf(false)
        var calls = 0
        compose.setContent {
            NotiflyTheme {
                TransactionRow(transaction, emptyMap(), {}, selectionMode = true, selected = selected,
                    onToggleSelection = { calls++; selected = !selected })
            }
        }
        compose.onNode(hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("₱2,450.50", substring = true)).performClick()
        compose.runOnIdle { assertEquals(1, calls); assertEquals(true, selected) }
    }

    @Test fun collapsedFabKeepsItsName() {
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(emptyPreferences())
        }
        val model = DemoTransactions().let { HomeModel(it, DemoAllowList(), AppPreferences(store), DemoLedger(it)) }
        compose.setContent { NotiflyTheme { HomeScreen(model) } }
        compose.waitUntil { model.state.value.rows.isNotEmpty() }
        compose.onNodeWithContentDescription("Add transaction").assertExists()
        // Two panes on expanded windows; the first scrollable is the balance and accounts.
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(3)
        compose.onNodeWithContentDescription("Add transaction").assertExists()
    }

    @Test fun homeAddButtonOpensTheNewEntryDirectly() {
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(emptyPreferences())
        }
        val source = DemoTransactions()
        val model = HomeModel(source, DemoAllowList(), AppPreferences(store), DemoLedger(source))
        val routes = mutableListOf<String>()
        compose.setContent {
            androidx.compose.runtime.LaunchedEffect(model) { model.events.collect { if (it is UiEvent.Navigate) routes.add(it.route) } }
            NotiflyTheme { HomeScreen(model) }
        }
        compose.waitUntil { model.state.value.loaded }
        listOf("Transactions", "Bills", "Accounts").forEach { label ->
            val card = compose.onNode(hasContentDescription("$label, ", substring = true))
            card.assertHasClickAction()
            val semantics = card.fetchSemanticsNode().config
            assertEquals(emptyList<androidx.compose.ui.text.AnnotatedString>(),
                semantics.getOrElse(SemanticsProperties.Text) { emptyList() })
            val descriptions = semantics[SemanticsProperties.ContentDescription]
            assertEquals(1, descriptions.size)
            org.junit.Assert.assertTrue(descriptions.single().matches(Regex("$label, \\d+ to review")))
            assertEquals(if (descriptions.single() == "$label, 0 to review") "All clear" else "Needs review",
                semantics[SemanticsProperties.StateDescription])
        }
        compose.onNodeWithContentDescription("Add transaction").performClick()
        compose.waitUntil { routes.lastOrNull() == "edit/0" }
        compose.onNodeWithText("Bill").assertDoesNotExist()
    }

    @Test fun newEntryOffersTheOtherRecordsFromItsTopBar() {
        val model = DemoTransactions().let { EditorModel(it, 0, ledger = DemoLedger(it), apps = DemoAllowList()) }
        val chosen = mutableListOf<String>()
        compose.setContent { NotiflyTheme { EditorDestination("Add transaction", SnackbarHostState(), model, emptyMap(), addOther = { chosen.add(it) }) {} } }
        compose.waitUntil { model.state.value.ready }
        listOf("Bill" to "bill/0", "Debt" to "debt-edit/0", "Savings goal" to "goal-edit/0",
            "Mission" to "todo-edit/0", "Note" to "note-edit/0").forEach { (label, route) ->
            compose.onNodeWithContentDescription("Add something else").performClick()
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
            compose.waitUntil { chosen.lastOrNull() == route }
        }
        // Unsaved input asks before the form is replaced.
        compose.runOnIdle { model.edit(title = "[TEST] unsaved") }
        compose.onNodeWithContentDescription("Add something else").performClick()
        compose.onNodeWithText("Note").performClick()
        compose.onNodeWithText("Discard changes?").assertIsDisplayed()
        compose.runOnIdle { assertEquals(5, chosen.size) }
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertEquals("note-edit/0", chosen.last()); assertEquals(6, chosen.size) }
    }

    @Test fun roundedSettingsGroupRejectsCornerTaps() {
        var clicks = 0
        compose.setContent { NotiflyTheme { SettingsGroup { SettingsRow("Rounded setting", onClick = { clicks++ }) } } }
        compose.onNodeWithText("Rounded setting").performTouchInput { click(androidx.compose.ui.geometry.Offset(1f, 1f)) }
        compose.runOnIdle { assertEquals(0, clicks) }
        compose.onNodeWithText("Rounded setting").performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun hidingNextBillPreservesWrappedRowHeight() {
        var hidden by mutableStateOf(false)
        compose.setContent {
            NotiflyTheme {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.width(220.dp)) {
                    NextBillLine(NextBill("[TEST] Electricity", 123456789L, -2), 0, hidden) {}
                    androidx.compose.material3.Text("Below bill")
                }
            }
        }
        val before = compose.onNodeWithText("Below bill").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { hidden = true }
        compose.onNodeWithContentDescription("Amount hidden").assertExists()
        assertEquals(before, compose.onNodeWithText("Below bill").fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { hidden = false }
        assertEquals(before, compose.onNodeWithText("Below bill").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun moneyFieldGroupsWhileEditingAndPadsOnBlur() {
        var value by mutableStateOf("")
        lateinit var focus: androidx.compose.ui.focus.FocusManager
        compose.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            NotiflyTheme { MoneyField(value, { value = it }, label = { androidx.compose.material3.Text("Amount") }) }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("1,234.5")
        compose.runOnIdle { assertEquals("1234.5", value) }
        compose.onNodeWithText("₱", useUnmergedTree = true).assertExists()
        compose.runOnIdle { focus.clearFocus(force = true) }
        compose.runOnIdle { assertEquals("1234.50", value) }
    }

    @Test fun connectedButtonsKeepSingleSelectionAtLargeText() {
        var selected by mutableStateOf(0)
        compose.setContent {
            val density = LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.5f)) {
                NotiflyTheme { Segments(listOf("Once", "Weekly", "Monthly", "Yearly"), selected) { selected = it } }
            }
        }
        compose.onNodeWithText("Monthly").assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithText("Once").assertIsNotSelected()
        compose.onNodeWithText("Monthly").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(2, selected) }
    }

    @Test fun hideAmountsToggleObscuresHomeFigures() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        }
        val model = DemoTransactions().let { HomeModel(it, DemoAllowList(), AppPreferences(store), DemoLedger(it)) }
        compose.setContent { NotiflyTheme { HomeScreen(model) } }
        val full = hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("₱2,450.50", substring = true)
        compose.waitUntil { model.state.value.rows.isNotEmpty() }
        // Recent rows are in the last scrollable: the only one on phones, the side pane on expanded windows.
        compose.onAllNodes(hasScrollAction()).onLast().performScrollToNode(full)
        compose.onNode(full).assertExists()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0)
        compose.onNodeWithContentDescription("Hide amounts").performClick()
        compose.waitUntil { model.state.value.hideAmounts }
        compose.onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasContentDescription("SM Supermarket", substring = true))
        compose.onNode(full).assertDoesNotExist()
        compose.onNode(hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("Needs review", substring = true)).assertExists()
        compose.onAllNodesWithContentDescription("Amount hidden").onFirst().assertExists()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0)
        compose.onNodeWithContentDescription("Hide amounts").performClick()
        compose.waitUntil { !model.state.value.hideAmounts }
        compose.onAllNodes(hasScrollAction()).onLast().performScrollToNode(full)
        compose.onNode(full).assertExists()
    }

    @Test fun editorShowsFieldErrorsOnFields() {
        val model = DemoTransactions().let { EditorModel(it, 0, ledger = DemoLedger(it), apps = DemoAllowList()) }
        compose.setContent { NotiflyTheme { EditorScreen(model) } }
        compose.waitUntil { model.state.value.ready }
        compose.onNodeWithText("Save transaction").performClick()
        compose.onNodeWithText("Add a description.").assertExists()
        compose.onNodeWithText("Enter an amount above zero, with at most two decimal places.").assertExists()
    }

    @Test fun timePickerCancelPreservesValueAndConfirmUpdatesIt() {
        var time by mutableStateOf("14:30")
        var updates = 0
        compose.setContent {
            NotiflyTheme {
                DateTimeFields("2026-09-26", time, onDate = {}, onTime = { time = it; updates++ })
            }
        }
        compose.onNodeWithContentDescription("Choose time").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals("14:30", time); assertEquals(0, updates) }
        compose.onNodeWithContentDescription("Choose time").performClick()
        compose.onNodeWithText("OK").performClick()
        compose.runOnIdle { assertEquals("14:30", time); assertEquals(1, updates) }
    }

    @Test fun expandedSearchHidesFiltersAfterKeyboardDismissal() {
        val source = DemoTransactions()
        val model = TransactionsModel(source, DemoLedger(source))
        var keyboard: SoftwareKeyboardController? = null
        var imeVisible = false
        compose.setContent {
            keyboard = LocalSoftwareKeyboardController.current
            imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            NotiflyTheme { TransactionsScreen(model) }
        }
        compose.onNodeWithText("All").assertExists()
        compose.onNode(hasSetTextAction()).performClick()
        compose.onAllNodesWithContentDescription("Close search").onLast().assertExists()
        compose.runOnIdle { keyboard?.hide() }
        compose.waitUntil { !imeVisible }
        compose.onNodeWithText("All").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Close search").onLast().performClick()
        compose.onNodeWithText("All").assertExists()
    }

    @Test fun bulkDeleteRequiresConfirmation() {
        val model = DemoTransactions().let { TransactionsModel(it, DemoLedger(it)) }
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.waitUntil { model.state.value.rows.isNotEmpty() }
        compose.onNode(hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("₱2,450.50", substring = true))
            .performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Delete selected transactions").performClick()
        compose.onNodeWithText("Delete 1 transaction?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNode(hasContentDescription("SM Supermarket", substring = true)).assertExists()
    }

    @Test fun logCardAnnouncesExpandedState() {
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                transform(emptyPreferences())
        }
        val preferences = AppPreferences(store)
        val model = LogModel(DemoCaptures(), preferences)
        compose.setContent {
            org.koin.compose.KoinApplication(application = { modules(org.koin.dsl.module { single { preferences } }) }) {
                NotiflyTheme { LogScreen(model) }
            }
        }
        compose.waitUntil { model.state.value.captures.isNotEmpty() }
        compose.onNodeWithText("GCash · Parsed")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }
}
