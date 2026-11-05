package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class AppCategoryControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun suggestionCanBeAcceptedChangedAndClearedInBothThemes() {
        val rows = MutableStateFlow(listOf(
            AllowedApp("com.global.foodpanda.android", "[TEST] Food delivery with a long app name", "Other", true),
            AllowedApp("test.bank", "[TEST] Bank", "Bank", true, finance = true)))
        var failSave = true
        val apps = object : AllowListRepository by DemoAllowList() {
            override fun observeAll() = rows
            override fun observeInstalled() = rows
            override suspend fun setCategory(packageName: String, categoryId: Long?) {
                require(!failSave) { "[TEST] Cannot save category" }
                rows.value = rows.value.map { if (it.packageName == packageName) it.copy(categoryId = categoryId) else it }
            }
        }
        val ledger = DemoLedger(DemoTransactions())
        val namedLikeClear = kotlinx.coroutines.runBlocking {
            ledger.saveCategory(ph.notifly.domain.model.Category(name = "No app category", type = ph.notifly.domain.model.TransactionType.EXPENSE))
        }
        val model = AllowListModel(apps, StaticAppCatalog(), ledger = ledger)
        var dark by mutableStateOf(false)
        compose.setContent {
            DisposableEffect(model) { onDispose { model.viewModelScope.cancel() } }
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.5f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { AllowListScreen(model) }
                }
            }
        }
        compose.waitUntil { model.state.value.apps.size == 2 }
        listOf(false, true).forEach { mode ->
            compose.runOnIdle { dark = mode }
            compose.onNodeWithContentDescription("Category for [TEST] Bank").assertDoesNotExist()
            compose.onNodeWithContentDescription("Category for [TEST] Food delivery with a long app name").performClick()
            compose.onNodeWithText("Suggested: Food").performClick()
            compose.onNodeWithText("Save").performClick()
            if (!mode) {
                compose.onNodeWithText("[TEST] Cannot save category").assertIsDisplayed()
                compose.onNodeWithText("Category for [TEST] Food delivery with a long app name").assertIsDisplayed()
                compose.runOnIdle { failSave = false }
                compose.onNodeWithText("Save").performClick()
            }
            compose.waitUntil { rows.value.first().categoryId != null }
            compose.onNodeWithText("Food").assertIsDisplayed()
            capture("app-category-${if (mode) "dark" else "light"}")
            compose.onNodeWithContentDescription("Category for [TEST] Food delivery with a long app name").performClick()
            compose.onNode(hasText("Food") and hasSetTextAction()).performClick()
            compose.onNodeWithText("Shopping").performClick()
            compose.onNodeWithText("Save").performClick()
            compose.onNodeWithText("Shopping").assertIsDisplayed()
            compose.onNodeWithContentDescription("Category for [TEST] Food delivery with a long app name").performClick()
            compose.onNode(hasText("Shopping") and hasSetTextAction()).performClick()
            compose.onNodeWithText("No app category").performClick()
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil { rows.value.first().categoryId == namedLikeClear }
            compose.onNodeWithContentDescription("Category for [TEST] Food delivery with a long app name").performClick()
            compose.onNodeWithText("Remove app category").performClick()
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil { rows.value.first().categoryId == null }
        }
    }

    private fun capture(name: String) {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = java.io.File(context.getExternalFilesDir(null), "app-category-evidence").apply { mkdirs() }
        java.io.File(directory, "$name.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
