package ph.notifly.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class CategorySuggestionsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun lightSuggestionIsOptionalAndEditable() = suggestion(ThemeMode.LIGHT, 1f)
    @Test fun darkSuggestionAtLargeTextIsOptionalAndEditable() = suggestion(ThemeMode.DARK, 1.5f)

    @Test fun acceptedSuggestionIsNotReplacedByTheRunnerUp() {
        var value by mutableStateOf("Other")
        compose.setContent {
            NotiflyTheme(themeMode = ThemeMode.LIGHT) {
                CompositionLocalProvider(LocalCategoryChoices provides mapOf(1L to 4L, 3L to 2L)) {
                    Column(Modifier.width(320.dp)) {
                        CategoryField(value, listOf("Other", "Food", "Shopping"),
                            categoryIds = mapOf("Food" to 1L, "Other" to 2L, "Shopping" to 3L)) { value = it }
                    }
                }
            }
        }
        compose.onNodeWithText("Suggested: Food").performClick()
        compose.runOnIdle { assertEquals("Food", value) }
        compose.onAllNodesWithText("Suggested:", substring = true).assertCountEquals(0)
        compose.runOnIdle { value = "Shopping" }
        compose.onNodeWithText("Suggested: Food").assertIsDisplayed()
    }
    private fun suggestion(mode: ThemeMode, scale: Float) {
        var value by mutableStateOf("Other")
        val counts = mapOf(1L to 4L)
        compose.setContent {
            NotiflyTheme(themeMode = mode) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalCategoryChoices provides counts,
                    LocalDensity provides Density(density.density, scale)) {
                    Column(Modifier.width(320.dp)) {
                        CategoryField(value, listOf("Other", "Food"), categoryIds = mapOf("Food" to 1L, "Other" to 2L)) { value = it }
                    }
                }
            }
        }
        compose.onNodeWithText("Suggested: Food").assertIsDisplayed().assertHasClickAction()
        compose.runOnIdle { assertEquals("Other", value); assertEquals(mapOf(1L to 4L), counts) }
        compose.onNodeWithText("Suggested: Food").performClick()
        compose.runOnIdle { assertEquals("Food", value) }
        compose.onNodeWithText("Suggested: Food").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("Category")).performClick()
        compose.onNodeWithText("Other").performClick()
        compose.runOnIdle { assertEquals("Other", value); assertEquals(mapOf(1L to 4L), counts) }
    }
}
