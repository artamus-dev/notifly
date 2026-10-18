package ph.notifly.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class NotificationIdentifiersUiTest {
    @get:Rule val compose = createComposeRule()

    private fun repository() = DemoTransactions(listOf(Transaction(
        id = 1, title = "[TEST] Identifier payment", amountMinor = 10000,
        type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
        category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_790_000_000_000),
        sourceApp = null, captureId = null, accountId = 1,
        identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "AbC/001"),
            NotificationIdentifier(IdentifierType.ORDER, "000123")),
    )))

    @Test fun searchFindsAnIdentifierThatIsAbsentFromTheDescription() {
        val source = repository()
        val model = TransactionsModel(source, DemoLedger(source))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("abc/001")
        compose.onAllNodes(hasSetTextAction()).onLast().performImeAction()
        compose.waitUntil { model.state.value.rows.size == 1 && model.state.value.query == "abc/001" }
        compose.onNode(hasContentDescription("[TEST] Identifier payment", substring = true)).assertExists()
    }

    @Test fun detailsShowTypedExactValuesInLightTheme() = details(ThemeMode.LIGHT, 1f)
    @Test fun detailsShowTypedExactValuesInDarkThemeAtLargeText() = details(ThemeMode.DARK, 1.5f)

    private fun details(theme: ThemeMode, fontScale: Float) {
        val source = repository()
        val model = EditorModel(source, 1, ledger = DemoLedger(source), apps = DemoAllowList())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = theme) { EditorScreen(model) }
            }
        }
        compose.waitUntil { model.state.value.ready }
        compose.onNodeWithText("AbC/001").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Reference ID").assertExists()
        compose.onNodeWithText("000123").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Order ID").assertExists()
        compose.runOnIdle { check(runBlocking { source.byId(1) }?.identifiers?.size == 2) }
    }
}
