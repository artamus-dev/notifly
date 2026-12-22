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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.SyncReviewKind
import ph.notifly.domain.repository.SyncMode
import ph.notifly.ui.ServerSyncSettings
import ph.notifly.ui.theme.NotiflyTheme

private fun displayFingerprint(fingerprint: String) = fingerprint.take(24).chunked(4).joinToString(" ")

@RunWith(AndroidJUnit4::class)
class ServerSyncLiveTest {
    private companion object { const val DATABASE = "server-sync-live.db" }
    @get:Rule val compose = createComposeRule()

    @Test fun exerciseLiveServer() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("phase").orEmpty()
        org.junit.Assume.assumeTrue("Requires explicit live-server arguments", phase.isNotBlank())

        val base = ApplicationProvider.getApplicationContext<Context>()
        val context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = File(cacheDir, "server-sync-live-credentials").apply { mkdirs() }
        }
        // Kept between phases: each phase is a new process, so this also covers restarts.
        if (phase == "pair") context.deleteDatabase(DATABASE)
        val database = Room.databaseBuilder<AppDatabase>(context, DATABASE)
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            database.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
            database.ledgerDao().seedCategories()
            val sync = AndroidServerSync(context, database)
            val dao = database.transactionDao()
            val ledger = SyncLedger(database, TransactionRepositoryImpl(dao, bills = database.billDao(), database = database))
            suspend fun item() = ledger.observeItems().first().single()
            suspend fun synced() = dao.all().single { it.status == "CONFIRMED" && it.amountMinor < 1_000_000 }
            suspend fun setAmount(amount: Long) = dao.saveLocally(synced().copy(amountMinor = amount))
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
                    dao.saveLocally(TransactionEntity(title = "[TEST] Draft", amountMinor = 500, currency = "PHP",
                        type = "EXPENSE", status = "NEEDS_REVIEW", category = "Other", occurredAtMillis = 1_790_000_000_001,
                        sourceApp = null, captureId = null, note = "[TEST] local", accountId = 1))
                    sync.sync()
                    assertEquals("Nothing may upload before approval", 1, dao.pendingChanges().size)
                    assertEquals(SyncMode.TWO_WAY, sync.state.value.mode)
                    ledger.approveMerge(requireNotNull(ledger.observeMerge().first()), linkMatches = true)
                    sync.sync()
                    assertTrue(sync.state.value.message, sync.state.value.message.startsWith("Synced"))
                    assertTrue(dao.pendingChanges().isEmpty())
                }
                "blocked" -> {
                    queue(); sync.sync()
                    assertEquals(1, dao.pendingChanges().size)
                    assertTrue(sync.state.value.message, sync.state.value.message.contains("approval"))
                }
                "receive" -> {
                    sync.sync()
                    assertTrue(dao.all().isEmpty())
                    val item = item()
                    assertEquals(SyncReviewKind.NEW, item.kind)
                    ledger.accept(listOf(item), 1)
                    sync.sync()
                    assertTrue(dao.pendingChanges().isEmpty())
                    setAmount(20_000); sync.sync()
                    assertTrue(sync.state.value.message, sync.state.value.message.startsWith("Synced 1"))
                }
                "conflict" -> {
                    setAmount(30_000); sync.sync()
                    val item = item()
                    assertEquals(SyncReviewKind.BOTH_CHANGED, item.kind)
                    assertEquals(20_000L, item.theirs!!.amountMinor)
                    assertEquals(30_000L, synced().amountMinor)
                    ledger.keepMine(item); sync.sync()
                    assertTrue(ledger.observeItems().first().isEmpty())
                }
                "adopt" -> {
                    sync.sync()
                    assertEquals(SyncReviewKind.CHANGED, item().kind)
                    assertEquals(20_000L, synced().amountMinor)
                    ledger.useTheirs(item()); sync.sync()
                    assertEquals(30_000L, synced().amountMinor)
                    assertTrue(dao.pendingChanges().isEmpty())
                }
                "deletion" -> {
                    sync.sync()
                    assertEquals(SyncReviewKind.DELETED, item().kind)
                    assertEquals(30_000L, synced().amountMinor)
                    ledger.useTheirs(item()); sync.sync()
                    assertTrue(dao.all().isEmpty() && dao.pendingChanges().isEmpty())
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
                    val id = synced().id
                    dao.deleteLocally(id); sync.sync()
                    assertTrue(dao.pendingChanges().none { it.transactionId == id })
                }
                else -> throw IllegalArgumentException("Unknown synthetic probe phase")
            }
        } finally {
            database.close()
        }
    }
}
