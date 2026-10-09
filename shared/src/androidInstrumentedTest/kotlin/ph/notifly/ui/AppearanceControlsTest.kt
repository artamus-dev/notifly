package ph.notifly.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class AppearanceControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun paletteAndModeSelectionsPersistAndExposeSelection() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        kotlinx.coroutines.runBlocking { preferences.setPalette(NotiflyPalette.Wallpaper) }
        val model = SettingsModel(preferences)
        compose.setContent {
            val state by model.state.collectAsState()
            NotiflyTheme(state.palette, state.themeMode) { AppearanceScreen(model) }
        }
        compose.waitUntil { model.state.value.palette == NotiflyPalette.Wallpaper }
        compose.onNodeWithText("Wallpaper").assertIsSelected().assertIsDisplayed()
        compose.onAllNodes(hasScrollAction()).onLast().performScrollToIndex(0)
        compose.onNodeWithText("Evergreen").performClick()
        compose.waitUntil { model.state.value.palette == NotiflyPalette.Evergreen }
        compose.onNodeWithText("Evergreen").assertIsSelected()
        compose.onNodeWithText("Dark").performClick()
        compose.waitUntil { model.state.value.themeMode == ThemeMode.DARK }
        compose.onNodeWithText("Dark").assertIsSelected()
        compose.onNodeWithText("Sample preview").assertExists()
        val reopened = AppPreferences(store)
        kotlinx.coroutines.runBlocking {
            org.junit.Assert.assertEquals(NotiflyPalette.Evergreen, reopened.palette.first())
            org.junit.Assert.assertEquals(ThemeMode.DARK, reopened.themeMode.first())
        }
    }
}
