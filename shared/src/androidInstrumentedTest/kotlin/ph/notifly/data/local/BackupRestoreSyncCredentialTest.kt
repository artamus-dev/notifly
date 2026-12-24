package ph.notifly.data.local

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.LedgerSummary
import ph.notifly.domain.repository.ServerIdentity

@RunWith(AndroidJUnit4::class)
class BackupRestoreSyncCredentialTest {
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var credential: File

    @Before fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "backup-credential-${System.nanoTime()}").apply { mkdirs() }
        val noBackup = File(root, "no-backup").apply { mkdirs() }
        val databases = File(root, "databases").apply { mkdirs() }
        context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = noBackup
            override fun getDatabasePath(name: String): File = if (File(name).isAbsolute) File(name) else File(databases, name)
        }
        credential = File(noBackup, "server-connection.v2")
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun pair() {
        val saved = JSONObject().put("serverId", "synthetic-server").put("serverName", "[TEST] Server")
            .put("pin", "0".repeat(64)).put("url", "https://localhost:6684")
            .put("name", "[TEST] Device").put("deviceId", "synthetic-device").put("token", "unused")
        credential.writeBytes(StorageEncryption(context).encrypt(saved.toString().encodeToByteArray(), "server-connection"))
    }

    private fun backup(): ByteArray = ByteArrayOutputStream().also {
        AppBackup.export(context, "", it, "synthetic-password".toCharArray())
    }.toByteArray()

    private suspend fun stage(bytes: ByteArray) = AppBackup.stage(context, bytes.inputStream(), "synthetic-password".toCharArray())

    private suspend fun AppDatabase.insert() = transactionDao().saveLocally(TransactionEntity(
        title = "[TEST] Restore", amountMinor = 1234, currency = "PHP", type = "EXPENSE",
        status = "CONFIRMED", category = "Other", occurredAtMillis = 1_790_000_000_000L,
        sourceApp = null, captureId = null, note = "", accountId = 1,
    ))

    @Test fun trustedRestorePreservesBothSequencesAndRequeuesWithNewIds(): Unit = runBlocking(Dispatchers.IO) {
        pair()
        val live = EncryptedDatabase.open(context)
        live.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
        val original = live.insert()
        val deleted = live.insert()
        live.transactionDao().deleteLocally(deleted)
        val deletedChange = live.transactionDao().pendingChanges().single { it.transactionId == deleted }
        val snapshot = backup()
        // Restore never deletes rows the backup does not know about (ADR 0013), so this one must not be queued.
        val later = live.insert()
        live.transactionDao().deleteLocally(later)
        val highChange = live.transactionDao().pendingChanges().maxOf { it.id }
        live.transactionDao().acknowledge(highChange)
        val sync = AndroidServerSync(context, live)
        val staged = stage(snapshot)
        assertTrue(sync.canResume(staged))
        assertTrue(sync.restore(staged))
        val restored = EncryptedDatabase.open(context)
        try {
            val restarted = AndroidServerSync(context, restored)
            assertTrue(restarted.state.value.paired)
            assertFalse(restarted.state.value.restorePaused)
            val pending = restored.transactionDao().pendingChanges()
            assertEquals(setOf(original, deleted), pending.map { it.transactionId }.toSet())
            assertTrue(pending.all { it.id > highChange })
            assertEquals("DELETE", pending.single { it.transactionId == deleted }.operation)
            assertTrue(pending.single { it.transactionId == deleted }.id > deletedChange.id)
            assertTrue(restored.insert() > later)
        } finally { restored.close() }
    }

    @Test fun twoWayRestoreComparesAgainAndQueuesOnlyWhatTheServerMayLack(): Unit = runBlocking(Dispatchers.IO) {
        pair()
        val live = EncryptedDatabase.open(context)
        live.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
        val agreed = live.insert()
        val unsent = live.insert()
        val dao = live.transactionDao()
        dao.acknowledge(dao.pendingChanges().single { it.transactionId == agreed }.id)
        live.syncDao().insert(SyncRecordEntity(syncId = "00000000-0000-4000-8000-000000000001", transactionId = agreed, baseRevision = 7))
        live.syncDao().saveState(SyncStateEntity(serverId = "synthetic-server", cursor = 9, comparing = false, compared = true))
        val snapshot = backup()
        live.insert()
        val highChange = dao.pendingChanges().maxOf { it.id }
        assertTrue(AndroidServerSync(context, live).restore(stage(snapshot)))
        val restored = EncryptedDatabase.open(context)
        try {
            assertEquals(SyncStateEntity(serverId = "synthetic-server", ownChangeFloor = highChange), restored.syncDao().savedState())
            assertEquals(7L, restored.syncDao().byTransaction(agreed)!!.baseRevision)
            val pending = restored.transactionDao().pendingChanges().single()
            assertEquals(unsent, pending.transactionId)
            assertTrue(pending.id > highChange)
        } finally { restored.close() }
    }

    @Test fun unverifiedRestorePausesAcrossRestartAndVerifiedRestoreCanResume(): Unit = runBlocking(Dispatchers.IO) {
        val live = EncryptedDatabase.open(context)
        live.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
        live.insert()
        val old = backup()
        pair()
        val trusted = backup()
        val sync = AndroidServerSync(context, live)
        val staged = stage(old)
        assertFalse(sync.canResume(staged))
        assertTrue(sync.restore(staged))
        val pausedDb = EncryptedDatabase.open(context)
        val paused = AndroidServerSync(context, pausedDb)
        assertTrue(paused.state.value.paired)
        assertTrue(paused.state.value.restorePaused)
        assertTrue(pausedDb.transactionDao().pendingChanges().isEmpty())
        assertFalse(paused.canResume(stage(backup()).also(AppBackup::discard)))
        assertTrue(paused.restore(stage(trusted)))
        val resumedDb = EncryptedDatabase.open(context)
        try {
            assertFalse(AndroidServerSync(context, resumedDb).state.value.restorePaused)
            assertEquals(1, resumedDb.transactionDao().pendingChanges().size)
        } finally { resumedDb.close() }
    }

    @Test fun failedReplaceKeepsCredential(): Unit = runBlocking(Dispatchers.IO) {
        pair()
        val original = credential.readBytes()
        val live = EncryptedDatabase.open(context)
        try {
            val missing = context.getDatabasePath("restore-missing.db")
            assertFalse(AndroidServerSync(context, live).restore(AppBackup.Staged(missing, "", LedgerSummary(0, 0, null, null))))
            assertTrue(original.contentEquals(credential.readBytes()))
        } finally { live.close() }
    }

    @Test fun queuedUploadSurvivesRetryAndProcessRecreation(): Unit = runBlocking(Dispatchers.IO) {
        pair()
        val submitted = mutableListOf<Long>()
        val applied = mutableSetOf<Long>()
        val responses = ArrayDeque(listOf(201, 503, -1, 200))
        val http = ServerHttp { url, _ ->
            FakeHttps(url) { json ->
                if (url.path != "/api/v1/sync/changes") return@FakeHttps 200 to JSONObject()
                val change = json.getJSONArray("changes").getJSONObject(0)
                val id = change.getLong("changeId")
                submitted += id
                val code = responses.removeFirst()
                if (code == -1 || code == 200) applied += id
                if (code == -1) throw SocketTimeoutException("Synthetic lost response after commit")
                val result = JSONObject().put("changeId", id).put("transactionId", change.getLong("transactionId"))
                    .put("outcome", "APPLIED")
                code to JSONObject().put("results", org.json.JSONArray().put(result))
            }
        }
        val live = EncryptedDatabase.open(context)
        val dao = live.transactionDao()
        live.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
        val queued = live.insert()
        val rejected = dao.saveLocally(requireNotNull(dao.byId(queued)).copy(
            id = 0, title = "[TEST] Exact amount", amountMinor = 9_007_199_254_740_992L,
        ))
        val sync = AndroidServerSync(context, live, http)
        val ids = dao.pendingChanges().map { it.id }
        assertFalse(sync.upload(background = true)) // A 201 with a valid-looking body must not acknowledge.
        assertEquals(ids, dao.pendingChanges().map { it.id })
        assertTrue(sync.upload(background = true))
        assertTrue(sync.upload(background = true))
        assertEquals(ids, dao.pendingChanges().map { it.id })
        live.close()

        val restored = EncryptedDatabase.open(context)
        try {
            val restarted = AndroidServerSync(context, restored, http)
            assertFalse(restarted.upload(background = true))
            assertEquals(listOf(rejected), restored.transactionDao().pendingChanges().map { it.transactionId })
            assertEquals(listOf(rejected), restarted.state.value.rejected.map { it.transactionId })
            assertEquals(List(4) { ids.first() }, submitted)
            assertEquals(setOf(ids.first()), applied)
        } finally { restored.close() }
    }

    @Test fun changingThePinRequiresConfirmedIdentityAndKeepsTheQueue(): Unit = runBlocking(Dispatchers.IO) {
        pair()
        val database = EncryptedDatabase.open(context)
        try {
            database.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET))
            database.insert()
            var discoveryId = "different-server"
            var requests = 0
            val http = ServerHttp { url, _ ->
                requests++
                FakeHttps(url) {
                    if (url.path != "/api/discovery") {
                        throw SSLHandshakeException("Synthetic pin mismatch").apply { initCause(ServerPinMismatch()) }
                    }
                    200 to JSONObject().put("serverId", discoveryId)
                }
            }
            val sync = AndroidServerSync(context, database, http)
            assertFalse(sync.upload(background = true))
            assertTrue(sync.state.value.certificateChanged)
            assertEquals(1, database.transactionDao().pendingChanges().size)

            val url = "https://127.0.0.1:6685"
            val identity = ServerIdentity("synthetic-server", "[TEST] Server", "A".repeat(64))
            val attemptsBeforeWrongIdentity = requests
            assertFalse(sync.trustReplacement(url, identity.copy(serverId = "different-server")))
            assertEquals(attemptsBeforeWrongIdentity, requests)
            assertFalse(sync.trustReplacement(url, identity))
            assertTrue(sync.state.value.certificateChanged)
            assertEquals("https://localhost:6684", sync.state.value.serverUrl)

            discoveryId = identity.serverId
            assertTrue(sync.trustReplacement(url, identity))
            val restarted = AndroidServerSync(context, database, http)
            assertEquals(identity.displayFingerprint, restarted.state.value.fingerprint)
            assertEquals(url, restarted.state.value.serverUrl)
            assertEquals(1, database.transactionDao().pendingChanges().size)
        } finally { database.close() }
    }

    private class FakeHttps(url: URL, val respond: (JSONObject) -> Pair<Int, JSONObject>) : HttpsURLConnection(url) {
        private val output = ByteArrayOutputStream()
        private val response by lazy { respond(if (output.size() == 0) JSONObject() else JSONObject(output.toString("UTF-8"))) }
        override fun getResponseCode() = response.first
        override fun getInputStream() = ByteArrayInputStream(response.second.toString().encodeToByteArray())
        override fun getOutputStream() = output
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates() = emptyArray<Certificate>()
    }
}
