package ph.notifly.domain.repository

import kotlinx.coroutines.flow.StateFlow

data class ServerIdentity(val serverId: String, val name: String, val fingerprint: String) {
    /** First 96 bits, grouped to compare with `notifly pair` and the dashboard. */
    val displayFingerprint: String get() = fingerprint.take(24).chunked(4).joinToString(" ")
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
)

data class RejectedSyncTransaction(val transactionId: Long, val title: String?, val reason: String)

interface ServerSync {
    val state: StateFlow<ServerSyncState>
    /** Reads the server identity over TLS without sending secrets; null on failure with the reason in state.message. */
    suspend fun probe(serverUrl: String): ServerIdentity?
    suspend fun pair(serverUrl: String, pairingCode: String, deviceName: String, server: ServerIdentity)
    suspend fun probeReplacement(serverUrl: String): ServerIdentity?
    suspend fun trustReplacement(serverUrl: String, server: ServerIdentity): Boolean
    suspend fun sync()
    /** Forget this app's credential; server registration and both ledgers remain intact. */
    suspend fun disconnect()
}
