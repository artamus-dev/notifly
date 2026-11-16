package ph.notifly.data.local

import android.content.Context
import android.util.AtomicFile
import androidx.room.useWriterConnection
import androidx.room.Transactor.SQLiteTransactionType
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import javax.net.ssl.SSLException
import org.json.JSONObject
import ph.notifly.domain.model.toSyncTransaction
import ph.notifly.domain.repository.ServerIdentity
import ph.notifly.domain.repository.ServerSync
import ph.notifly.domain.repository.ServerSyncState

/**
 * Delivers the existing durable queue; credentials never enter backups or telemetry.
 * They are AES-GCM encrypted with the Keystore key ([StorageEncryption]) and stored in
 * noBackupFilesDir; transport is TLS pinned to the SPKI confirmed at pairing.
 */
class AndroidServerSync(private val context: Context, private val database: AppDatabase) : ServerSync {
    private val dao = database.transactionDao()
    private val encryption = StorageEncryption(context)
    private val file = AtomicFile(File(context.noBackupFilesDir, CREDENTIAL_FILE))
    private val http = ServerHttp()
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(ServerSyncState())
    override val state = mutableState.asStateFlow()
    private var credential: JSONObject? = null

    /** Application-owned lifetime; foreground/manual checks use the same serialized operations. */
    internal fun start() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            combine(dao.observePendingCount(), state.map { it.paired }.distinctUntilChanged(), ::Pair)
                .collect { (count, paired) -> if (paired && count > 0) { delay(500); sync() } }
        }
        scope.launch {
            while (true) {
                delay(30_000)
                if (state.value.paired) sync()
            }
        }
    }

    init {
        try {
            if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
                credential = JSONObject(String(encryption.decrypt(file.readFully(), "server-connection"), Charsets.UTF_8))
                val saved = requireNotNull(credential)
                val identity = ServerIdentity(saved.getString("serverId"), saved.getString("serverName"), saved.getString("pin"))
                mutableState.value = ServerSyncState(true, http.normalizeUrl(saved.getString("url")), saved.getString("name"), "Paired · ready to sync",
                    serverName = identity.name, fingerprint = identity.displayFingerprint)
            }
        } catch (_: Exception) {
            credential = null
            mutableState.value = ServerSyncState(paired = true, message = "Saved connection is unavailable. Disconnect and pair again.")
        }
    }

    override suspend fun probe(serverUrl: String): ServerIdentity? = operation {
        val found = http.probe(http.normalizeUrl(serverUrl))
        mutableState.update { it.copy(message = "Check the fingerprint, then enter the pairing code") }
        ServerIdentity(found.serverId, found.name, found.fingerprint)
    }

    override suspend fun pair(serverUrl: String, pairingCode: String, deviceName: String, server: ServerIdentity) {
        operation {
        require(!state.value.paired) { "Disconnect before pairing another device identity." }
        val url = http.normalizeUrl(serverUrl)
        val name = deviceName.trim()
        require(name.isNotEmpty() && name.length <= 100) { "Enter a device name of 1–100 characters." }
        require(pairingCode.trim().isNotEmpty()) { "Enter the server pairing code." }
        val response = http.request(url, "/api/v1/devices", server.fingerprint, body = JSONObject()
            .put("pairingCode", pairingCode.trim())
            .put("device", JSONObject().put("name", name).put("appVersion", "1")))
        require(response.getJSONObject("server").getString("id") == server.serverId) { "The server identity changed. Check the server and pair again." }
        val token = response.getString("token")
        require(token.matches(Regex("nfy_[A-Za-z0-9_-]{43}"))) { "Invalid pairing response. Request a new code." }
        val saved = JSONObject().put("url", url).put("name", name).put("token", token)
            .put("deviceId", response.getJSONObject("device").getString("id"))
            .put("pin", server.fingerprint).put("serverId", server.serverId).put("serverName", server.name)
        // Queue a full first upload without discarding tombstones for deleted rows.
        transaction {
            dao.all().filter { it.status == "CONFIRMED" && it.currency == "PHP" }.forEach {
                dao.enqueue(PendingChangeEntity(transactionId = it.id, operation = "UPSERT"))
            }
        }
        val output = file.startWrite()
        try {
            output.write(encryption.encrypt(saved.toString().toByteArray(Charsets.UTF_8), "server-connection"))
            file.finishWrite(output)
        } catch (error: Throwable) { file.failWrite(output); throw error }
        credential = saved
        mutableState.update { it.copy(paired = true, serverUrl = url, deviceName = name, serverName = server.name,
            fingerprint = server.displayFingerprint, message = "Paired. Approve this device on a managed server, then sync.") }
        }
    }

    override suspend fun sync() {
        operation {
        val saved = credential ?: throw IllegalArgumentException("Pair this app with a server first.")
        val url = saved.getString("url")
        val token = saved.getString("token")
        val pin = saved.getString("pin")
        // Also checks revocation when the queue is empty.
        http.request(url, "/api/v1/devices/me", pin, token)
        var delivered = 0
        val skipped = mutableSetOf<Long>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val batch = transaction {
                val built = ArrayList<Pair<PendingChangeEntity, JSONObject>>()
                for (change in dao.pendingChanges()) {
                    if (built.size == 100) break
                    if (change.id in skipped) continue
                    // An entry over server limits stays queued (never acked, rounded or turned into a DELETE) and must not starve the rest.
                    try {
                        safe(change.id, positive = true); safe(change.transactionId, positive = true)
                        val row = if (change.operation == "UPSERT") dao.byId(change.transactionId) else null
                        require(change.operation == "UPSERT" || change.operation == "DELETE")
                        // A row that is gone or no longer a confirmed PHP transaction becomes a DELETE rather than wedging the queue.
                        val transaction = row?.takeIf { it.status == "CONFIRMED" }?.let { runCatching { it.toDomain().toSyncTransaction() }.getOrNull() }
                        val json = JSONObject().put("changeId", change.id).put("transactionId", change.transactionId)
                            .put("operation", if (transaction == null) "DELETE" else "UPSERT")
                        if (transaction != null) {
                            safe(transaction.amountMinor, positive = true); safe(transaction.feeMinor); safe(transaction.occurredAtMillis)
                            require(transaction.amountMinor <= MAX_SAFE - transaction.feeMinor) { "Amount plus fee exceeds the server's exact integer limit." }
                            require(transaction.title.length <= 1000 && transaction.category.isNotBlank() && transaction.category.length <= 200) { "A transaction title or category exceeds the server limit." }
                            json.put("transaction", JSONObject().put("id", transaction.id).put("title", transaction.title)
                                .put("amountMinor", transaction.amountMinor).put("currency", transaction.currency)
                                .put("type", transaction.type.name).put("category", transaction.category)
                                .put("occurredAtMillis", transaction.occurredAtMillis).put("feeMinor", transaction.feeMinor))
                        }
                        built += change to json
                    } catch (_: IllegalArgumentException) { skipped += change.id }
                }
                built
            }
            if (batch.isEmpty()) break
            val response = http.request(url, "/api/v1/sync/changes", pin, token,
                JSONObject().put("changes", JSONArray().also { array -> batch.forEach { array.put(it.second) } }))
            val results = response.getJSONArray("results")
            require(results.length() == batch.size) { "Incomplete sync acknowledgement. Pending changes were kept." }
            val expected = batch.associate { it.first.id to it.first.transactionId }
            val seen = mutableSetOf<Long>()
            for (index in 0 until results.length()) {
                val result = results.getJSONObject(index)
                val id = exactId(result, "changeId")
                require(seen.add(id) && expected[id] == exactId(result, "transactionId") &&
                    result.getString("outcome") in setOf("APPLIED", "SUPERSEDED")) { "Invalid sync acknowledgement. Pending changes were kept." }
            }
            transaction { batch.forEach { dao.acknowledge(it.first.id) } }
            delivered += batch.size
        }
        val overLimit = "${skipped.size} transaction(s) exceed server limits and stay queued"
        mutableState.update { it.copy(message = when {
            skipped.isEmpty() -> if (delivered == 0) "Connected · no pending changes" else "Synced $delivered changes to the server"
            delivered == 0 -> overLimit
            else -> "Synced $delivered changes; $overLimit"
        }) }
        }
    }

    override suspend fun disconnect() {
        operation {
            forgetCredential(context)
            credential = null
            mutableState.value = ServerSyncState(message = "Disconnected. Local and server transactions were kept.")
        }
    }

    private suspend fun <T> operation(block: suspend () -> T): T? = withContext(Dispatchers.IO) {
        mutex.withLock {
            mutableState.update { it.copy(busy = true) }
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: ServerHttpException) {
                mutableState.update { it.copy(message = when (error.status) {
                    401 -> "Device access was revoked. Disconnect and pair again."
                    403 -> "Server refused access. Check the pairing code or device approval; only the primary device can upload."
                    400 -> "Server rejected these changes. Pending changes were kept."
                    429 -> "Too many requests. Wait a minute and try again."
                    else -> "Server unavailable. Pending changes were kept."
                }) }
                null
            }
            catch (error: IllegalArgumentException) { mutableState.update { it.copy(message = error.message ?: "Invalid sync data. Pending changes were kept.") }; null }
            catch (error: SSLException) { mutableState.update { it.copy(message = "Server certificate does not match the fingerprint confirmed at pairing. Pending changes were kept.") }; null }
            catch (_: Exception) { mutableState.update { it.copy(message = "Could not connect securely to the server. Check the address and network; pending changes were kept.") }; null }
            finally {
                val count = withContext(NonCancellable) { dao.pendingChanges().size }
                mutableState.update { it.copy(busy = false, pendingCount = count) }
            }
        }
    }

    private suspend fun <T> transaction(block: suspend () -> T): T =
        database.useWriterConnection { connection -> connection.withTransaction(SQLiteTransactionType.IMMEDIATE) { block() } }

    private fun safe(value: Long, positive: Boolean = false) {
        require(value in (if (positive) 1L else 0L)..MAX_SAFE) { "A transaction exceeds the server's exact integer limit. Pending changes were kept." }
    }

    private fun exactId(json: JSONObject, key: String): Long {
        val value = json.get(key)
        require(value is Int || value is Long) { "Invalid sync acknowledgement. Pending changes were kept." }
        return (value as Number).toLong().also { safe(it, positive = true) }
    }

    companion object {
        private const val MAX_SAFE = 9_007_199_254_740_991L
        private const val CREDENTIAL_FILE = "server-connection.v2"
        private const val LEGACY_CREDENTIAL_FILE = "server-connection.v1"

        internal fun isPaired(context: Context) =
            listOf(CREDENTIAL_FILE, LEGACY_CREDENTIAL_FILE).any { File(context.noBackupFilesDir, it).exists() }

        /** A restored database rolls back change ids, so the device identity must not survive it. */
        internal fun forgetCredential(context: Context) {
            AtomicFile(File(context.noBackupFilesDir, CREDENTIAL_FILE)).delete()
            AtomicFile(File(context.noBackupFilesDir, LEGACY_CREDENTIAL_FILE)).delete()
        }
    }
}
