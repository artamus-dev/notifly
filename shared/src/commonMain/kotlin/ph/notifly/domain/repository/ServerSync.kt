package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class ServerIdentity(val serverId: String, val name: String, val fingerprint: String) {
    /** First 96 bits, grouped to compare with `notifly pair` and the dashboard. */
    val displayFingerprint: String get() = fingerprint.take(24).chunked(4).joinToString(" ")
}

/** What the paired server lets this device do. */
enum class SyncMode {
    /** Not asked yet. */
    UNKNOWN,
    /** The server has no administrator to approve devices, or predates two-way sync. */
    UPLOAD_ONLY,
    WAITING_FOR_APPROVAL,
    TWO_WAY,
}

data class ServerSyncState(
    val paired: Boolean = false,
    val serverUrl: String = "",
    val deviceName: String = "",
    val message: String = "Not paired",
    val busy: Boolean = false,
    val pendingCount: Int = 0,
    val serverName: String = "",
    val fingerprint: String = "", // display form
    val certificateChanged: Boolean = false,
    val restorePaused: Boolean = false,
    val rejected: List<RejectedSyncTransaction> = emptyList(),
    val mode: SyncMode = SyncMode.UNKNOWN,
)

data class RejectedSyncTransaction(val transactionId: Long, val title: String?, val reason: String)

/** A server advertised on the local network. Unverified: it only fills the URL field. */
data class NearbyServer(val name: String, val url: String)

interface ServerSync {
    val state: StateFlow<ServerSyncState>
    /** Scans the local network only while collected; once paired, lists only the paired server. */
    val nearbyServers: Flow<List<NearbyServer>>
    /** Reads the server identity over TLS without sending secrets; null on failure with the reason in state.message. */
    suspend fun probe(serverUrl: String): ServerIdentity?
    suspend fun pair(serverUrl: String, pairingCode: String, deviceName: String, server: ServerIdentity)
    suspend fun probeReplacement(serverUrl: String): ServerIdentity?
    suspend fun trustReplacement(serverUrl: String, server: ServerIdentity): Boolean
    suspend fun sync()
    /** Forget this app's credential; server registration and both ledgers remain intact. */
    suspend fun disconnect()
}
