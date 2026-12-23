package ph.notifly.data.local

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ph.notifly.domain.repository.NearbyServer

internal const val SERVICE_TYPE = "_notifly._tcp."
private const val MAX_TRACKED = 16
private const val MAX_LISTED = 8
private const val MAX_NAME = 64
private const val RESOLVE_TIMEOUT_MS = 10_000L
private const val RESOLVE_ATTEMPTS = 10
private const val RESOLVE_RETRY_MS = 500L

internal class AdvertisedService(
    val name: String,
    val attributes: Map<String, ByteArray?>,
    val addresses: List<InetAddress>,
    val port: Int,
)

/** Scans only while collected. A non-null [serverId] keeps only that server. */
internal fun discoverServers(context: Context, serverId: String?): Flow<List<NearbyServer>> {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return flowOf(emptyList())
    return advertisedServices(nsd).map { nearbyServerList(it, serverId) }.distinctUntilChanged()
}

/** mDNS is spoofable, so every value here is untrusted; only the fingerprint check establishes identity. */
internal fun nearbyServerList(services: List<AdvertisedService>, serverId: String?): List<NearbyServer> =
    services.mapNotNull { it.toNearbyServer(serverId) }.distinctBy { it.url }.take(MAX_LISTED)

private fun AdvertisedService.toNearbyServer(serverId: String?): NearbyServer? {
    if (serverId != null && attributes["id"]?.decodeToString() != serverId) return null
    val scheme = attributes["scheme"]?.decodeToString()
    if (scheme != null && scheme != "https" || port !in 1..65535) return null
    val usable = addresses.filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isMulticastAddress }
    // A link-local IPv6 address needs its scope id, which normalizeUrl cannot carry.
    val host = usable.firstOrNull { it is Inet4Address }?.hostAddress
        ?: usable.firstOrNull { !it.isLinkLocalAddress }?.hostAddress?.let { "[${it.substringBefore('%')}]" }
        ?: return null
    val url = try { ServerHttp().normalizeUrl("https://$host:$port") } catch (_: IllegalArgumentException) { return null }
    val label = name.filterNot {
        it.isISOControl() || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR
    }.trim().take(MAX_NAME).dropLastWhile { it.isHighSurrogate() }
    return NearbyServer(label.ifEmpty { "Notifly server" }, url)
}

private sealed interface NsdEvent {
    class Found(val info: NsdServiceInfo) : NsdEvent
    class Resolved(val name: String, val info: NsdServiceInfo) : NsdEvent
    class Unresolved(val name: String) : NsdEvent
    class Retry(val info: NsdServiceInfo) : NsdEvent
    class Lost(val name: String) : NsdEvent
}

private fun advertisedServices(nsd: NsdManager): Flow<List<AdvertisedService>> = flow {
    // Callbacks only post here, so late ones are ignored and the maps stay on one coroutine.
    val events = Channel<NsdEvent>(Channel.UNLIMITED)
    val tracked = LinkedHashMap<String, AdvertisedService?>()
    val callbacks = HashMap<String, NsdManager.ServiceInfoCallback>()
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) { events.trySend(NsdEvent.Found(info)) }
        override fun onServiceLost(info: NsdServiceInfo) { events.trySend(NsdEvent.Lost(info.serviceName)) }
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    emit(emptyList())
    coroutineScope {
        // Before API 34 only one resolve can run at a time.
        val unresolved = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        launch {
            for (info in unresolved) {
                val resolved = nsd.resolve(info)
                if (resolved != null) events.send(NsdEvent.Resolved(info.serviceName, resolved))
                // Requeue: a later "found" is ignored for a tracked name, and a hung resolve fails the ones behind it.
                else launch { delay(RESOLVE_RETRY_MS); events.send(NsdEvent.Retry(info)) }
            }
        }
        try {
            quietly { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            for (event in events) {
                when (event) {
                    is NsdEvent.Found -> {
                        val name = event.info.serviceName
                        if (name in tracked || tracked.size >= MAX_TRACKED) continue
                        tracked[name] = null
                        if (Build.VERSION.SDK_INT >= 34) {
                            val callback = object : NsdManager.ServiceInfoCallback {
                                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) { events.trySend(NsdEvent.Resolved(name, serviceInfo)) }
                                override fun onServiceLost() { events.trySend(NsdEvent.Unresolved(name)) }
                                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                                override fun onServiceInfoCallbackUnregistered() = Unit
                            }
                            callbacks[name] = callback
                            quietly { nsd.registerServiceInfoCallback(event.info, Executor { it.run() }, callback) }
                        } else unresolved.send(event.info)
                    }
                    is NsdEvent.Resolved -> if (event.name in tracked) tracked[event.name] = event.info.advertised(event.name)
                    is NsdEvent.Retry -> if (event.info.serviceName in tracked) unresolved.send(event.info)
                    is NsdEvent.Unresolved -> if (event.name in tracked) tracked[event.name] = null
                    is NsdEvent.Lost -> {
                        tracked.remove(event.name)
                        callbacks.remove(event.name)?.let { nsd.unregister(it) }
                    }
                }
                emit(tracked.values.filterNotNull())
            }
        } finally {
            // Both calls throw when the listener never registered.
            quietly { nsd.stopServiceDiscovery(listener) }
            callbacks.values.forEach { nsd.unregister(it) }
        }
    }
}

private fun NsdManager.unregister(callback: NsdManager.ServiceInfoCallback) {
    if (Build.VERSION.SDK_INT >= 34) quietly { unregisterServiceInfoCallback(callback) }
}

@Suppress("DEPRECATION")
private suspend fun NsdManager.resolve(info: NsdServiceInfo): NsdServiceInfo? {
    // A resolve cannot be cancelled, so one from an earlier scan may still be active.
    repeat(RESOLVE_ATTEMPTS) {
        val result = CompletableDeferred<Pair<NsdServiceInfo?, Int>>()
        quietly {
            resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) { result.complete(serviceInfo to 0) }
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { result.complete(null to errorCode) }
            })
        }
        val (resolved, error) = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { result.await() } ?: return null
        if (error != NsdManager.FAILURE_ALREADY_ACTIVE) return resolved
        delay(RESOLVE_RETRY_MS)
    }
    return null
}

@Suppress("DEPRECATION")
private fun NsdServiceInfo.advertised(name: String) = AdvertisedService(
    name, attributes, if (Build.VERSION.SDK_INT >= 34) hostAddresses else listOfNotNull(host), port,
)

private inline fun quietly(block: () -> Unit) {
    try { block() } catch (_: RuntimeException) {}
}
