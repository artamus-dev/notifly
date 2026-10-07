package ph.notifly.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class SnackbarHostTest {
    @get:Rule val compose = createComposeRule()
    private val state = SnackbarHostState()
    private var result: SnackbarResult? = null
    private var requestedTimeout: Long? = null
    private var containsControls = false

    private fun start(duration: SnackbarDuration, action: String? = null) {
        val accessibility = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long, containsIcons: Boolean,
                containsText: Boolean, containsControls: Boolean,
            ): Long {
                requestedTimeout = originalTimeoutMillis
                this@SnackbarHostTest.containsControls = containsControls
                assertTrue(containsText)
                return originalTimeoutMillis * 2
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides accessibility) {
                NotiflyTheme { AppSnackbarHost(state) }
            }
            LaunchedEffect(Unit) { result = state.showSnackbar("[TEST] Feedback", actionLabel = action, duration = duration) }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun assertTimed(duration: SnackbarDuration, base: Long, action: String? = null) {
        start(duration, action)
        assertEquals(base, requestedTimeout)
        assertEquals(action != null, containsControls)
        compose.mainClock.advanceTimeBy(base + 100)
        compose.runOnIdle { assertNotNull(state.currentSnackbarData) }
        compose.mainClock.advanceTimeBy(base)
        compose.runOnIdle {
            assertNull(state.currentSnackbarData)
            assertEquals(SnackbarResult.Dismissed, result)
        }
    }

    @Test fun shortTimeoutUsesAccessibilityRecommendation() = assertTimed(SnackbarDuration.Short, 2_000L)

    @Test fun longTimeoutWithoutActionUsesAccessibilityRecommendation() = assertTimed(SnackbarDuration.Long, 4_000L)

    @Test fun shortTimeoutWithActionHonorsRequestedDuration() = assertTimed(SnackbarDuration.Short, 2_000L, "Undo")

    @Test fun indefiniteMessageAnnouncesAndSupportsAccessibleDismissal() {
        start(SnackbarDuration.Indefinite)
        compose.mainClock.advanceTimeBy(60_000)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertIsDisplayed().performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            assertNull(requestedTimeout)
            assertNull(state.currentSnackbarData)
            assertEquals(SnackbarResult.Dismissed, result)
        }
    }

    @Test fun indefiniteActionRemainsAvailableUntilPerformed() {
        start(SnackbarDuration.Indefinite, "Undo")
        compose.mainClock.advanceTimeBy(60_000)
        compose.onNodeWithText("Undo").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            assertNull(requestedTimeout)
            assertNull(state.currentSnackbarData)
            assertEquals(SnackbarResult.ActionPerformed, result)
        }
    }
}
