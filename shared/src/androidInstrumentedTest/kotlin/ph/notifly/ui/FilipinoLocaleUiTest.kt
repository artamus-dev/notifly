package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import java.util.Locale
import kotlin.time.Clock

/** Filipino copy at 200% font scale stays readable and actionable; data is synthetic `[TEST]` rows only. */
@RunWith(AndroidJUnit4::class)
class FilipinoLocaleUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val original = Locale.getDefault()

    @Before fun filipino() = Locale.setDefault(Locale.forLanguageTag("fil-PH"))
    @After fun restore() = Locale.setDefault(original)

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
            NotiflyTheme { Column(Modifier.verticalScroll(rememberScrollState())) { content() } }
        }
    }

    @Test fun homeSetupCardShowsFilipinoActions() {
        val progress = setupProgress(SetupFacts(accessOn = true, listeningApps = 2), emptySet(), emptySet())
        var skipped = false
        show { HomeSetupCard(progress, offerTour = true, open = {}, skip = { skipped = true }, startTour = {}) }
        compose.onNodeWithText("Tapusin ang setup").assertIsDisplayed()
        compose.onNodeWithText("Tumingin-tingin muna").assertExists()
        compose.onNodeWithText("Laktawan ang guide").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { check(skipped) }
    }

    @Test fun batchConfirmUsesFilipinoPluralsAndKeepsConfirmReachable() {
        val now = Clock.System.now()
        fun row(id: Long) = Transaction(id = id, title = "[TEST] Kape $id", amountMinor = 15_000,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = now,
            sourceApp = null, captureId = null, accountId = 1)
        val rows = listOf(row(1), row(2), row(3))
        var confirmed = false
        show { ReviewBatchDialog(reviewBatch(rows, duplicateIds = setOf(3)), busy = false, dismiss = {}, confirm = { confirmed = true }) }
        compose.onNodeWithText("I-confirm ang 2 transaction?").assertIsDisplayed()
        compose.onNodeWithText("Hindi kasama ang 1 posibleng duplicate. I-review nang hiwalay ang bawat grupo.").performScrollTo().assertIsDisplayed()
        // Money keeps its exact peso format in every language.
        compose.onNodeWithText("PHP · Expense: ₱300.00").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("I-confirm").assertIsEnabled().performClick()
        compose.runOnIdle { check(confirmed) }
    }

    @Test fun unsupportedLanguageFallsBackToEnglish() {
        Locale.setDefault(Locale.FRENCH)
        val progress = setupProgress(SetupFacts(), emptySet(), emptySet())
        show { HomeSetupCard(progress, offerTour = false, open = {}, skip = {}, startTour = {}) }
        compose.onNodeWithText("Finish setting up").assertIsDisplayed()
    }
}
