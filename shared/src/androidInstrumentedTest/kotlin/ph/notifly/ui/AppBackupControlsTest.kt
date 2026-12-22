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
import ph.notifly.domain.model.LedgerSummary
import ph.notifly.domain.model.ScheduledBackup
import ph.notifly.domain.model.ScheduledBackupIssue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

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
        progress.assertIsDisplayed()
        compose.onNodeWithText("Restore from backup").assertHasNoClickAction()
        compose.runOnIdle { assertEquals(1, restores); busy = false }
        progress.assertDoesNotExist()
        compose.onNodeWithText("Back up all data").assertHasClickAction()
        compose.onNodeWithText("Restore from backup").assertHasClickAction()
    }

    private fun capture(node: SemanticsNodeInteraction, name: String) {
        val screenshot = node.captureToImage().asAndroidBitmap()
        File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), name).outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }

    @Test fun weeklyBackupRowTurnsOnOffAndNamesAFailure() {
        val now = Instant.parse("2026-11-17T04:00:00Z")
        var setups = 0
        var stops = 0
        val saved = ScheduledBackup("[TEST] folder", "[TEST] sealed", now - 2.days)
        var files by mutableStateOf(AppBackupFiles(true, setUpSchedule = { setups++ }, stopSchedule = { stops++ }))
        var theme by mutableStateOf(ThemeMode.LIGHT)
        compose.setContent { NotiflyTheme(themeMode = theme) { Surface { Column { AppBackupControls(false, {}, files, now) } } } }
        compose.onNodeWithText("Change backup folder or password").assertDoesNotExist()
        compose.onNodeWithText("Weekly backup").assertIsOff().performClick()
        compose.runOnIdle { assertEquals(1, setups); files = files.copy(lastBackup = now - 2.days, schedule = saved) }
        capture(compose.onRoot(), "weekly-backup-on.png")
        compose.onNodeWithText("Change backup folder or password").performClick()
        compose.runOnIdle { assertEquals(2, setups); files = files.copy(schedule = saved.copy(issue = ScheduledBackupIssue.FOLDER)) }
        compose.onNodeWithText("Last weekly backup failed. Reconnect the folder, or choose it again below.").assertIsDisplayed()
        capture(compose.onRoot(), "weekly-backup-failed.png")
        compose.runOnIdle { theme = ThemeMode.DARK }
        capture(compose.onRoot(), "weekly-backup-failed-dark.png")
        compose.onNodeWithText("Weekly backup").assertIsOn().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }

    @Test fun rowShowsBackupAgeAndPreviewDecidesTheRestore() {
        val now = Instant.parse("2026-11-17T04:00:00Z")
        var files by mutableStateOf(AppBackupFiles(true))
        var theme by mutableStateOf(ThemeMode.LIGHT)
        var confirmed = 0
        var cancelled = 0
        compose.setContent {
            NotiflyTheme(themeMode = theme) { Surface { Column { AppBackupControls(false, {}, files, now) } } }
        }
        compose.onNodeWithText("Last backup", substring = true).assertDoesNotExist()
        compose.onNodeWithText("No backup yet", substring = true).assertDoesNotExist()
        compose.runOnIdle { files = AppBackupFiles(true, firstAdded = now - 2.days) }
        compose.onNodeWithText("No backup yet. Save an encrypted", substring = true).assertIsDisplayed()
        compose.runOnIdle { files = AppBackupFiles(true, lastBackup = now - 43.days) }
        compose.onNodeWithText("Last backup 43 days ago. Back up now so recent records can be restored.").assertIsDisplayed()
        capture(compose.onRoot(), "backup-stale.png")

        val backup = LedgerSummary(1, 1, now - 60.days, now - 50.days)
        val device = LedgerSummary(12, 2, now - 60.days, now - 1.days)
        compose.runOnIdle { files = AppBackupFiles(true, preview = RestorePreview(backup, device, syncWillPause = true,
            confirm = { confirmed++ }, cancel = { cancelled++ })) }
        compose.onNodeWithText("Replace all data?").assertIsDisplayed()
        compose.onNodeWithText("1 transaction · 1 account").assertIsDisplayed()
        compose.onNodeWithText("12 transactions · 2 accounts").assertIsDisplayed()
        compose.onNodeWithText("This backup is older than the data on this device. Anything added since is lost.").assertIsDisplayed()
        compose.onNodeWithText("Server uploads will pause because this backup could not be verified for the current pairing.").assertIsDisplayed()
        capture(compose.onNode(isDialog()), "restore-preview.png")
        compose.runOnIdle { theme = ThemeMode.DARK }
        capture(compose.onNode(isDialog()), "restore-preview-dark.png")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Replace all data").performClick()
        compose.runOnIdle { assertEquals(1, cancelled); assertEquals(1, confirmed) }

        compose.runOnIdle { files = AppBackupFiles(true, preview = RestorePreview(device, backup, syncWillPause = false, {}, {})) }
        compose.onNodeWithText("This backup is older", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Server uploads will pause", substring = true).assertDoesNotExist()
    }
}
