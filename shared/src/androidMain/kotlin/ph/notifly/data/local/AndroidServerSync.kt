package ph.notifly.data.local

import android.content.Context
import android.net.Network
import android.util.AtomicFile
import androidx.room.useWriterConnection
import androidx.room.Transactor.SQLiteTransactionType
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import javax.net.ssl.SSLException
import org.json.JSONObject
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.MAX_SYNC_INTEGER
import ph.notifly.domain.model.syncTextLength
import ph.notifly.domain.model.toSyncTransaction
import ph.notifly.domain.repository.NearbyServer
import ph.notifly.domain.repository.ServerIdentity
import ph.notifly.domain.repository.RejectedSyncTransaction
import ph.notifly.domain.repository.ServerSync
import ph.notifly.domain.repository.ServerSyncState
import ph.notifly.domain.repository.SyncMode

/**
 * Delivers the existing durable queue; credentials never enter backups or telemetry.
 * They are AES-GCM encrypted with the Keystore key ([StorageEncryption]) and stored in
 * noBackupFilesDir; transport is TLS pinned to the SPKI confirmed at pairing.
 */
class AndroidServerSync internal constructor(
    private val context: Context,
    private val database: AppDatabase,
    private val http: ServerHttp,
) : ServerSync {
    constructor(context: Context, database: AppDatabase) : this(context, database, ServerHttp())

    private val dao = database.transactionDao()
    private val ledger = SyncLedger(database, TransactionRepositoryImpl(dao, bills = database.billDao(), database = database))
    private val encryption = StorageEncryption(context)
    private val file = AtomicFile(File(context.noBackupFilesDir, CREDENTIAL_FILE))
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(ServerSyncState())
    override val state = mutableState.asStateFlow()
    override val nearbyServers = flow<List<NearbyServer>> {
        val paired = state.value.paired
        val serverId = credential?.getString("serverId")
        // An unreadable saved connection has no id to match, so offer nothing.
        if (!paired || serverId != null) emitAll(discoverServers(context, serverId.takeIf { paired }))
    }
    @Volatile private var credential: JSONObject? = null
    private var restoring = false
    private var started = false

    /** The observer schedules work promptly; the periodic job covers death before scheduling. */
    internal fun start() {
        started = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            state.map { it.paired to (!it.restorePaused && !it.certificateChanged) }.distinctUntilChanged().collectLatest { (paired, enabled) ->
                if (!paired) return@collectLatest
                dao.observePendingChanges().distinctUntilChanged().collect {
                    val deliverable = mutex.withLock {
                        if (restoring) return@withLock false
                        refreshQueue() && enabled
                    }
                    if (deliverable) ServerSyncJob.enqueue(context)
                }
            }
        }
        if (credential != null) ServerSyncJob.keepScheduled(context)
    }

    init {
        try {
            if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
                credential = readCredential(context)
                val saved = requireNotNull(credential)
                val identity = ServerIdentity(saved.getString("serverId"), saved.getString("serverName"), saved.getString("pin"))
                val paused = saved.optBoolean("restorePaused")
                mutableState.value = ServerSyncState(true, http.normalizeUrl(saved.getString("url")), saved.getString("name"),
                    if (paused) "Uploads are paused. Restore a backup verified for this pairing to resume." else "Paired · ready to sync",
                    serverName = identity.name, fingerprint = identity.displayFingerprint, restorePaused = paused,
                    mode = if (saved.optBoolean(TWO_WAY)) SyncMode.TWO_WAY else SyncMode.UNKNOWN)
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

    override suspend fun probeReplacement(serverUrl: String): ServerIdentity? = operation {
        val saved = requireNotNull(credential) { "No saved server connection." }
        val found = http.probe(http.normalizeUrl(serverUrl))
        require(found.serverId == saved.getString("serverId")) { "This address belongs to a different server." }
        ServerIdentity(found.serverId, found.name, found.fingerprint)
    }

    override suspend fun trustReplacement(serverUrl: String, server: ServerIdentity): Boolean = operation {
        val saved = requireNotNull(credential) { "No saved server connection." }
        val url = http.normalizeUrl(serverUrl)
        require(server.serverId == saved.getString("serverId")) { "This address belongs to a different server." }
        // Recheck discovery over the confirmed key before the token can leave this device.
        require(http.request(url, "/api/discovery", server.fingerprint).getString("serverId") == server.serverId) {
            "The server identity changed. Check the fingerprint again."
        }
        val updated = JSONObject(saved.toString()).put("url", url).put("pin", server.fingerprint).put("serverName", server.name)
        saveCredential(updated)
        val paused = updated.optBoolean("restorePaused")
        mutableState.update { it.copy(serverUrl = url, serverName = server.name, fingerprint = server.displayFingerprint,
            certificateChanged = false, message = if (paused) it.message else "Server fingerprint confirmed. Ready to sync.") }
        if (started && !paused) ServerSyncJob.enqueue(context)
        true
    } ?: false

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
            ledger.beginPairing(server.serverId)
            dao.all().filter { it.status == "CONFIRMED" && it.currency == "PHP" }.forEach {
                dao.enqueue(PendingChangeEntity(transactionId = it.id, operation = "UPSERT"))
            }
        }
        saveCredential(saved)
        mutableState.update { it.copy(paired = true, serverUrl = url, deviceName = name, serverName = server.name,
            fingerprint = server.displayFingerprint, message = "Paired. Approve this device on a managed server, then sync.",
            mode = SyncMode.UNKNOWN) }
        if (started) ServerSyncJob.keepScheduled(context)
        }
    }

    override suspend fun sync() { upload() }

    /** Returns whether the system should retry using its backoff policy. */
    internal suspend fun upload(network: Network? = null, background: Boolean = false): Boolean {
        var retry = false
        operation(onFailure = { error ->
            retry = when (error) {
                is ServerHttpException -> error.status == 429 || error.status in 500..599
                is SSLException -> false
                is IOException -> true
                else -> false
            }
        }) {
        if (state.value.restorePaused || background && (credential == null || state.value.certificateChanged)) return@operation
        val saved = credential ?: throw IllegalArgumentException("Pair this app with a server first.")
        val url = saved.getString("url")
        val token = saved.getString("token")
        val pin = saved.getString("pin")
        // Checks revocation and the sync mode; an empty queue still has to receive other devices' changes.
        val device = http.request(url, "/api/v1/devices/me", pin, token, network = network)
        // A server that does not list this refuses the whole batch when a name is in it.
        val accountNames = device.optBoolean("syncAccountNames")
        val mode = when (device.optString("syncMode")) {
            "TWO_WAY" -> SyncMode.TWO_WAY
            "WAITING" -> SyncMode.WAITING_FOR_APPROVAL
            else -> SyncMode.UPLOAD_ONLY
        }
        mutableState.update { it.copy(mode = mode) }
        if (mode == SyncMode.TWO_WAY) return@operation twoWay(saved, network, accountNames)
        require(!saved.optBoolean(TWO_WAY) || mode == SyncMode.WAITING_FOR_APPROVAL) {
            "This server no longer offers two-way sync, so nothing was sent. Disconnect and pair again to continue."
        }
        require(mode != SyncMode.WAITING_FOR_APPROVAL) { "Waiting for approval. Approve this device in the server dashboard, then sync." }
        queueAccountNames(accountNames)
        var delivered = 0
        val skipped = mutableSetOf<Long>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val batch = transaction {
                val built = ArrayList<Pair<PendingChangeEntity, JSONObject>>()
                for (change in dao.pendingChanges()) {
                    if (built.size == 100) break
                    if (change.id in skipped) continue
                    val row = if (change.operation == "UPSERT") dao.byId(change.transactionId) else null
                    if (rejection(change, row) != null) {
                        skipped += change.id
                    } else {
                        val transaction = row?.takeIf { it.status == "CONFIRMED" && it.currency == "PHP" }?.toDomain()?.toSyncTransaction()
                        val json = JSONObject().put("changeId", change.id).put("transactionId", change.transactionId)
                            .put("operation", if (transaction == null) "DELETE" else "UPSERT")
                        if (transaction != null) {
                            json.put("transaction", JSONObject().put("id", transaction.id).put("title", transaction.title)
                                .put("amountMinor", transaction.amountMinor).put("currency", transaction.currency)
                                .put("type", transaction.type.name).put("category", transaction.category)
                                .put("occurredAtMillis", transaction.occurredAtMillis).put("feeMinor", transaction.feeMinor)
                                .putAccountNames(if (accountNames) dao.syncAccountNames(row) else null))
                        }
                        built += change to json
                    }
                }
                built
            }
            if (batch.isEmpty()) break
            val response = http.request(url, "/api/v1/sync/changes", pin, token,
                JSONObject().put("changes", JSONArray().also { array -> batch.forEach { array.put(it.second) } }), network)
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
        mutableState.update { it.copy(certificateChanged = false, message = when {
            skipped.isEmpty() -> if (delivered == 0) "Connected · no pending changes" else "Synced $delivered changes to the server"
            delivered == 0 -> overLimit
            else -> "Synced $delivered changes; $overLimit"
        }) }
        }
        return retry
    }

    /** Queues the rows of every account whose name the server has not been sent yet: all of them at first, later the renamed. */
    private suspend fun queueAccountNames(accepted: Boolean) {
        if (!accepted) return forgetAccountNames()
        val ledger = database.ledgerDao()
        val sent = requireNotNull(credential).optJSONObject(ACCOUNT_NAMES)
        val names = ledger.accounts()
        val changed = names.filter { sent?.opt(it.id.toString()) != it.name }
        if (changed.isEmpty()) return
        changed.forEach { ledger.enqueueAccountName(it.id) }
        saveCredential(JSONObject(requireNotNull(credential).toString())
            .put(ACCOUNT_NAMES, JSONObject().also { json -> names.forEach { json.put(it.id.toString(), it.name) } }))
    }

    private fun forgetAccountNames() {
        val saved = requireNotNull(credential)
        if (saved.has(ACCOUNT_NAMES)) saveCredential(JSONObject(saved.toString()).apply { remove(ACCOUNT_NAMES) })
    }

    /** Receives first, so an upload is always based on what the server holds now. */
    private suspend fun twoWay(saved: JSONObject, network: Network?, accountNames: Boolean) {
        // The server refuses the upload-only protocol from the first request on.
        if (!saved.optBoolean(TWO_WAY)) saveCredential(JSONObject(saved.toString()).put(TWO_WAY, true))
        val url = saved.getString("url")
        val token = saved.getString("token")
        val pin = saved.getString("pin")
        ledger.connected(saved.getString("serverId"))
        // Comparing drops queued rows the server already has, so every name is sent again once it is over.
        if (ledger.awaitsApproval()) forgetAccountNames()
        do {
            currentCoroutineContext().ensureActive()
            val after = ledger.cursor()
            val page = TwoWayProtocol.page(http.request(url, TwoWayProtocol.pagePath(after), pin, token, network = network))
            require(page.nextAfter == null || page.nextAfter == page.rows.lastOrNull()?.revision) {
                "The server sent changes this app cannot read. Nothing was changed." }
            ledger.receive(after, page.rows, page.headRevision, last = page.nextAfter == null)
        } while (page.nextAfter != null)
        if (!ledger.awaitsApproval()) queueAccountNames(accountNames)
        var delivered = 0
        val skipped = mutableSetOf<Long>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val batch = ledger.outgoing(TwoWayProtocol.PAGE, accountNames) { change, row -> (rejection(change, row) != null).also { if (it) skipped += change.id } }
            if (batch.isEmpty()) break
            val results = TwoWayProtocol.results(http.request(url, TwoWayProtocol.CHANGES, pin, token, TwoWayProtocol.request(batch), network), batch)
            ledger.delivered(results)
            delivered += results.count { it.second is OutgoingResult.Applied }
        }
        val approval = ledger.awaitsApproval()
        mutableState.update { it.copy(certificateChanged = false, message = when {
            approval -> "Compared with the server. Check the first sync before anything is uploaded."
            skipped.isNotEmpty() -> "Synced $delivered changes; ${skipped.size} transaction(s) exceed server limits and stay queued"
            delivered == 0 -> "Connected · up to date"
            else -> "Synced $delivered changes to the server"
        }) }
    }

    override suspend fun disconnect() {
        operation {
            ledger.endPairing()
            forgetCredential(context)
            credential = null
            if (started) ServerSyncJob.cancel(context)
            mutableState.value = ServerSyncState(message = "Disconnected. Local and server transactions were kept.")
        }
    }

    internal fun canResume(staged: AppBackup.Staged): Boolean =
        staged.pairingId != null && staged.pairingId == credential?.optString("deviceId")

    internal suspend fun restore(staged: AppBackup.Staged): Boolean = mutex.withLock {
        if (!staged.database.isFile) return@withLock false
        val saved = credential
        val resume = canResume(staged)
        val pause = saved != null && !resume && !saved.optBoolean("restorePaused")
        restoring = true
        if (pause) saveCredential(JSONObject(saved.toString()).put("restorePaused", true))
        val replaced = try {
            AppBackup.replace(context, staged, database, resume)
        } catch (error: Exception) {
            if (pause) saveCredential(requireNotNull(saved))
            throw error
        }
        if (!replaced && pause) saveCredential(requireNotNull(saved))
        // The new database is already safe. If saving fails, the pairing stays paused.
        if (replaced && resume && saved != null && saved.optBoolean("restorePaused")) {
            runCatching { saveCredential(JSONObject(saved.toString()).put("restorePaused", false)) }
        }
        replaced
    }

    private fun saveCredential(saved: JSONObject) = synchronized(credentialLock) {
        val output = file.startWrite()
        try {
            output.write(encryption.encrypt(saved.toString().toByteArray(Charsets.UTF_8), "server-connection"))
            file.finishWrite(output)
        } catch (error: Throwable) { file.failWrite(output); throw error }
        credential = saved
    }

    private suspend fun <T> operation(onFailure: (Exception) -> Unit = {}, block: suspend () -> T): T? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (restoring) return@withLock null
            mutableState.update { it.copy(busy = true) }
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: ServerHttpException) {
                onFailure(error)
                mutableState.update { it.copy(message = when (error.status) {
                    401 -> "Device access was revoked. Disconnect and pair again."
                    403 -> "Server refused access. Check the pairing code or device approval. Without an administrator, only the primary device can upload."
                    400 -> "Server rejected these changes. Pending changes were kept."
                    409 -> "The server refused an out-of-date upload. Pending changes were kept."
                    429 -> "Too many requests. Wait a minute and try again."
                    else -> "Server unavailable. Pending changes were kept."
                }) }
                null
            }
            catch (error: IllegalArgumentException) { onFailure(error); mutableState.update { it.copy(message = error.message ?: "Invalid sync data. Pending changes were kept.") }; null }
            catch (error: SSLException) {
                onFailure(error)
                val mismatch = generateSequence<Throwable>(error) { it.cause }.any { it is ServerPinMismatch }
                mutableState.update {
                    if (mismatch) it.copy(certificateChanged = it.paired, message = "The server fingerprint changed. Pending changes were kept.")
                    else it.copy(message = "Could not establish a secure connection. Pending changes were kept.")
                }
                null
            }
            catch (error: Exception) { onFailure(error); mutableState.update { it.copy(message = "Could not connect securely to the server. Check the address and network; pending changes were kept.") }; null }
            finally {
                try { withContext(NonCancellable) { if (state.value.paired) refreshQueue() } }
                finally { mutableState.update { it.copy(busy = false) } }
            }
        }
    }

    private suspend fun <T> transaction(block: suspend () -> T): T =
        database.useWriterConnection { connection -> connection.withTransaction(SQLiteTransactionType.IMMEDIATE) { block() } }

    private suspend fun refreshQueue(): Boolean {
        val (count, rejected) = transaction {
            val changes = dao.pendingChanges()
            val rows = dao.pendingRows().associateBy { it.id }
            changes.size to changes.mapNotNull { change -> rejection(change, rows[change.transactionId]) }
        }
        mutableState.update { it.copy(pendingCount = count, rejected = rejected) }
        return count > rejected.size
    }

    private fun rejection(change: PendingChangeEntity, row: TransactionEntity?): RejectedSyncTransaction? {
        val reason = when {
            change.id !in 1..MAX_SYNC_INTEGER || change.transactionId !in 1..MAX_SYNC_INTEGER -> "The change or transaction ID exceeds the server limit."
            change.operation != "DELETE" && change.operation != "UPSERT" -> "The server cannot accept this change."
            change.operation == "DELETE" || row == null || row.status != "CONFIRMED" || row.currency != "PHP" -> return null
            syncTextLength(row.title) !in 1..1000 -> "The server requires a title of 1–1,000 characters."
            syncTextLength(row.category) !in 1..200 -> "The server requires a category of 1–200 characters."
            row.amountMinor !in 1..MAX_SYNC_INTEGER || row.feeMinor !in 0..MAX_SYNC_INTEGER || row.amountMinor > MAX_SYNC_INTEGER - row.feeMinor ->
                "The amount, including any fee, is outside the server's exact range."
            row.occurredAtMillis !in 0..8_640_000_000_000_000L -> "The date is outside the server's supported range."
            runCatching { row.toDomain().toSyncTransaction() }.isFailure -> "The server cannot accept these transaction details."
            else -> return null
        }
        return RejectedSyncTransaction(change.transactionId, row?.title, reason)
    }

    private fun safe(value: Long, positive: Boolean = false) {
        require(value in (if (positive) 1L else 0L)..MAX_SYNC_INTEGER) { "A transaction exceeds the server's exact integer limit. Pending changes were kept." }
    }

    private fun exactId(json: JSONObject, key: String): Long {
        val value = json.get(key)
        require(value is Int || value is Long) { "Invalid sync acknowledgement. Pending changes were kept." }
        return (value as Number).toLong().also { safe(it, positive = true) }
    }

    companion object {
        private const val TWO_WAY = "twoWay"
        /** The names last queued for this server, by account id. */
        private const val ACCOUNT_NAMES = "accountNames"
        private const val CREDENTIAL_FILE = "server-connection.v2"
        private const val LEGACY_CREDENTIAL_FILE = "server-connection.v1"
        private val credentialLock = Any()

        private fun readCredential(context: Context): JSONObject = synchronized(credentialLock) {
            val file = AtomicFile(File(context.noBackupFilesDir, CREDENTIAL_FILE))
            JSONObject(StorageEncryption(context).decrypt(file.readFully(), "server-connection").decodeToString())
        }

        private fun backupDigest(snapshot: File): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            snapshot.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    digest.update(buffer, 0, size)
                }
            }
            return digest.digest()
        }

        internal fun backupProof(context: Context, snapshot: File): ByteArray? {
            val saved = runCatching { readCredential(context) }.getOrNull() ?: return null
            if (saved.optBoolean("restorePaused")) return null
            return StorageEncryption(context).encrypt(backupDigest(snapshot), "backup-pairing:${saved.getString("deviceId")}")
        }

        internal fun verifyBackupProof(context: Context, snapshot: File, proof: ByteArray): String? {
            val id = runCatching { readCredential(context).getString("deviceId") }.getOrNull() ?: return null
            val expected = runCatching { StorageEncryption(context).decrypt(proof, "backup-pairing:$id") }.getOrNull()
            return id.takeIf { expected != null && MessageDigest.isEqual(expected, backupDigest(snapshot)) }
        }

        internal fun forgetCredential(context: Context) = synchronized(credentialLock) {
            AtomicFile(File(context.noBackupFilesDir, CREDENTIAL_FILE)).delete()
            AtomicFile(File(context.noBackupFilesDir, LEGACY_CREDENTIAL_FILE)).delete()
        }
    }
}
