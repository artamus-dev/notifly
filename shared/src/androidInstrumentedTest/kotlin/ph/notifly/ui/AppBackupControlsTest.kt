package ph.notifly.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import androidx.compose.ui.unit.dp

@RunWith(AndroidJUnit4::class)
class AppBackupControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun progressBlocksActionsAndClearsWhenWorkFinishes() {
        var busy by mutableStateOf(false)
        var exports = 0
        var restores = 0
        var theme by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent {
            NotiflyTheme(themeMode = theme) {
                Surface {
                    Column {
                        AppBackupControls(false, {}, AppBackupFiles(true, busy,
                            export = { exports++; busy = true }, restore = { restores++; busy = true }))
                    }
                }
            }
        }
        val progress = compose.onNodeWithContentDescription("Backing up or restoring data")
        progress.assertDoesNotExist()
        compose.onNodeWithText("Back up all data").performClick()
        progress.assertIsDisplayed()
        progress.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for ((name, mode) in listOf("backup-progress.png" to ThemeMode.LIGHT, "backup-progress-dark.png" to ThemeMode.DARK)) {
            compose.runOnIdle { theme = mode }
            val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
            File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
        }
        compose.onNodeWithText("Back up all data").assertHasNoClickAction()
        compose.onNodeWithText("Restore from backup").assertHasNoClickAction()
        compose.runOnIdle { assertEquals(1, exports); busy = false }
        progress.assertDoesNotExist()

        compose.onNodeWithText("Restore from backup").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, restores) }
        compose.onNodeWithText("Restore from backup").performClick()
        compose.onNodeWithText("Choose backup").performClick()
        progress.assertIsDisplayed()
        compose.onNodeWithText("Restore from backup").assertHasNoClickAction()
        compose.runOnIdle { assertEquals(1, restores); busy = false }
        progress.assertDoesNotExist()
        compose.onNodeWithText("Back up all data").assertHasClickAction()
        compose.onNodeWithText("Restore from backup").assertHasClickAction()
    }
}
