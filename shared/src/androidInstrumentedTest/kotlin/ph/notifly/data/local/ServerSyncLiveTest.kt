package ph.notifly.data.local

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.ui.ServerSyncSettings
import ph.notifly.ui.theme.NotiflyTheme

private fun displayFingerprint(fingerprint: String) = fingerprint.take(24).chunked(4).joinToString(" ")

@RunWith(AndroidJUnit4::class)
class ServerSyncLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exerciseLiveServer() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("phase").orEmpty()
        org.junit.Assume.assumeTrue("Requires explicit live-server arguments", phase.isNotBlank())

        val base = ApplicationProvider.getApplicationContext<Context>()
        val context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = File(cacheDir, "server-sync-live-credentials").apply { mkdirs() }
        }
        val database = Room.inMemoryDatabaseBuilder<AppDatabase>(context)
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            database.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
            database.ledgerDao().seedCategories()
            val sync = AndroidServerSync(context, database)
            val dao = database.transactionDao()
            suspend fun queue(amount: Long = 12_345) = dao.saveLocally(TransactionEntity(
                title = "[TEST] LAN sync", amountMinor = amount, currency = "PHP", type = "EXPENSE",
                status = "CONFIRMED", category = "Other", occurredAtMillis = 1_790_000_000_000,
                sourceApp = null, captureId = null, note = "[TEST] private note", accountId = 1,
            ))

            when (phase) {
                "pair" -> {
                    sync.disconnect()
                    val serverUrl = requireNotNull(args.getString("serverUrl"))
                    val pairingCode = requireNotNull(args.getString("pairingCode"))
                    val deviceName = args.getString("deviceName") ?: "[TEST] Device"
                    val expectedFingerprint = displayFingerprint(requireNotNull(args.getString("fingerprint")))
                    compose.setContent { NotiflyTheme { ServerSyncSettings(sync) {} } }
                    compose.onNodeWithText("Server URL").performTextInput(serverUrl)
                    compose.onNodeWithText("Check server").performClick()
                    compose.waitUntil(15_000) {
                        !sync.state.value.busy &&
                            compose.onAllNodesWithText("Fingerprint: ", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    val shown = compose.onAllNodesWithText("Fingerprint: ", substring = true).fetchSemanticsNodes()
                        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString { it.text }
                    assertTrue("Expected fingerprint $expectedFingerprint but UI showed: $shown", shown.contains(expectedFingerprint))
                    compose.onNodeWithText("Device name").performTextInput(deviceName)
                    compose.onNodeWithText("Pairing code").performTextInput(pairingCode)
                    val probed = sync.state.value.message
                    compose.onNodeWithText("Pair").performClick()
                    // Pairing launches asynchronously, so wait for its own result rather than the probe's idle state.
                    compose.waitUntil(15_000) { !sync.state.value.busy && sync.state.value.message != probed }
                    assertTrue(sync.state.value.message, sync.state.value.paired)
                    assertTrue(sync.state.value.message, sync.state.value.message.startsWith("Paired"))
                    compose.onNodeWithText(serverUrl).assertIsDisplayed()
                    compose.onNodeWithText(deviceName).assertIsDisplayed()
                    compose.onNodeWithText(pairingCode).assertDoesNotExist()
                    assertEquals(expectedFingerprint, sync.state.value.fingerprint)
                }
                "restore" -> assertTrue(sync.state.value.message, sync.state.value.paired)
                "pinned" -> {
                    assertTrue(sync.state.value.message, sync.state.value.paired)
                    assertEquals(displayFingerprint(requireNotNull(args.getString("fingerprint"))), sync.state.value.fingerprint)
                }
                "upload" -> {
                    queue()
                    dao.saveLocally(TransactionEntity(title = "[TEST] Draft", amountMinor = 500, currency = "PHP",
                        type = "EXPENSE", status = "NEEDS_REVIEW", category = "Other", occurredAtMillis = 1_790_000_000_001,
                        sourceApp = null, captureId = null, note = "[TEST] local", accountId = 1))
                    sync.sync()
                    assertTrue(sync.state.value.message, sync.state.value.message.startsWith("Synced"))
                    assertTrue(dao.pendingChanges().isEmpty())
                }
                "blocked" -> {
                    queue(); sync.sync()
                    assertEquals(1, dao.pendingChanges().size)
                    assertTrue(sync.state.value.message.contains("primary"))
                }
                "revoked" -> {
                    queue(); sync.sync()
                    assertEquals(1, dao.pendingChanges().size)
                    assertTrue(sync.state.value.message.contains("revoked"))
                }
                "unsafe" -> {
                    val unsafeId = queue(9_007_199_254_740_992L)
                    dao.deleteLocally(queue())
                    sync.sync()
                    assertEquals(listOf(unsafeId), dao.pendingChanges().map { it.transactionId })
                    assertTrue(sync.state.value.message.contains("limit"))
                }
                "delete" -> {
                    val id = queue(); sync.sync()
                    dao.deleteLocally(id); sync.sync()
                    assertTrue(dao.pendingChanges().isEmpty())
                }
                else -> throw IllegalArgumentException("Unknown synthetic probe phase")
            }
        } finally {
            database.close()
        }
    }
}
