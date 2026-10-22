package ph.notifly.ui

import androidx.compose.foundation.layout.Column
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

@RunWith(AndroidJUnit4::class)
class AppBackupControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun progressBlocksActionsAndClearsWhenWorkFinishes() {
        var busy by mutableStateOf(false)
        var exports = 0
        var restores = 0
        compose.setContent {
            NotiflyTheme {
                Column {
                    AppBackupControls(false, {}, AppBackupFiles(true, busy,
                        export = { exports++; busy = true }, restore = { restores++; busy = true }))
                }
            }
        }
        val progress = compose.onNodeWithContentDescription("Backing up or restoring data")
        progress.assertDoesNotExist()
        compose.onNodeWithText("Back up all data").performClick()
        progress.assertIsDisplayed()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.getExternalFilesDir(null), "backup-progress.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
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
