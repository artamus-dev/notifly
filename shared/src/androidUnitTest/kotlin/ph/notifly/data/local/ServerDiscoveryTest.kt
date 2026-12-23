package ph.notifly.data.local

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.test.core.app.ApplicationProvider
import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ph.notifly.domain.repository.NearbyServer

@RunWith(RobolectricTestRunner::class)
class ServerDiscoveryTest {
    private fun ip(literal: String) = InetAddress.getByName(literal)

    private fun linkLocal() = Inet6Address.getByAddress(null, byteArrayOf(0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1), 3)

    private fun service(
        vararg addresses: InetAddress,
        name: String = "Home",
        port: Int = 6684,
        id: String? = "server-1",
        scheme: String? = "https",
    ) = AdvertisedService(name, mapOf("id" to id?.toByteArray(), "scheme" to scheme?.toByteArray()), addresses.toList(), port)

    private fun list(vararg services: AdvertisedService, serverId: String? = null) = nearbyServerList(services.toList(), serverId)

    @Test fun prefersIpv4AndBracketsIpv6() {
        assertEquals(listOf(NearbyServer("Home", "https://192.168.1.10:6684")), list(service(ip("fd00::1"), ip("192.168.1.10"))))
        val url = list(service(linkLocal(), ip("fd00::1"))).single().url
        assertEquals("https://[${ip("fd00::1").hostAddress}]:6684", url)
        assertEquals(url, ServerHttp().normalizeUrl(url))
    }

    @Test fun rejectsUnusableAdvertisements() {
        val address = ip("192.168.1.10")
        assertEquals(emptyList<NearbyServer>(), list(
            service(linkLocal()), service(), service(ip("127.0.0.1")), service(ip("0.0.0.0")), service(ip("224.0.0.251")),
            service(address, port = 0), service(address, port = 65536), service(address, scheme = "http"),
        ))
        assertEquals(1, list(service(address, scheme = null, id = null)).size)
    }

    @Test fun cleansAndCapsNames() {
        val address = ip("192.168.1.10")
        assertEquals("Home server", list(service(address, name = "Ho\u0000me\u202E\n server ")).single().name)
        assertEquals("a".repeat(64), list(service(address, name = "a".repeat(200))).single().name)
        assertEquals("a".repeat(63), list(service(address, name = "a".repeat(63) + "\uD83D\uDE00")).single().name)
        assertEquals("Notifly server", list(service(address, name = "\u0007")).single().name)
    }

    @Test fun filtersByIdAndDropsDuplicatesAndOverflow() {
        val mine = service(ip("192.168.1.10"))
        val other = service(ip("192.168.1.11"), id = "server-2")
        val anonymous = service(ip("192.168.1.12"), id = null)
        assertEquals(listOf("https://192.168.1.10:6684"), list(mine, other, anonymous, serverId = "server-1").map { it.url })
        assertEquals(1, list(mine, mine).size)
        assertEquals(8, list(*Array(20) { service(ip("192.168.1.${it + 1}")) }).size)
    }

    private val manager = ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(NsdManager::class.java)

    private fun info(name: String, address: String? = null) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = SERVICE_TYPE
        if (address != null) {
            @Suppress("DEPRECATION")
            host = ip(address)
            port = 6684
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.collect(into: MutableList<List<NearbyServer>>) =
        backgroundScope.launch { discoverServers(ApplicationProvider.getApplicationContext(), null).collect { into += it } }
            .also { runCurrent() }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [33])
    @Test fun resolvesOneAtATimeAndStopsOnCancel() = runTest {
        val seen = mutableListOf<List<NearbyServer>>()
        val job = collect(seen)
        val listener = shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single()
        listener.onServiceFound(info("a"))
        listener.onServiceFound(info("b"))
        listener.onServiceFound(info("a"))
        runCurrent()
        assertEquals(emptyList<Any>(), shadowOf(manager).getResolveListeners(info("b")).orEmpty())
        shadowOf(manager).getResolveListeners(info("a")).orEmpty().single().onServiceResolved(info("a", "192.168.1.10"))
        runCurrent()
        val late = shadowOf(manager).getResolveListeners(info("b")).orEmpty().single()
        assertEquals(listOf("https://192.168.1.10:6684"), seen.last().map { it.url })

        listener.onServiceLost(info("a"))
        runCurrent()
        assertEquals(emptyList<NearbyServer>(), seen.last())

        job.cancel()
        runCurrent()
        assertEquals(emptyList<Any>(), shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty())
        late.onServiceResolved(info("b", "192.168.1.11"))
        listener.onServiceFound(info("c"))
        runCurrent()
        assertEquals(emptyList<NearbyServer>(), seen.last())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [33])
    @Test fun retriesAFailedResolve() = runTest {
        val seen = mutableListOf<List<NearbyServer>>()
        collect(seen)
        shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single().onServiceFound(info("a"))
        runCurrent()
        val first = shadowOf(manager).getResolveListeners(info("a")).orEmpty().single()
        first.onResolveFailed(info("a"), NsdManager.FAILURE_INTERNAL_ERROR)
        advanceTimeBy(1_000)
        runCurrent()
        val retry = shadowOf(manager).getResolveListeners(info("a")).orEmpty().last()
        assertNotSame(first, retry)
        retry.onServiceResolved(info("a", "192.168.1.10"))
        runCurrent()
        assertEquals(listOf("https://192.168.1.10:6684"), seen.last().map { it.url })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [33])
    @Test fun aServiceLostWhileQueuedIsNeverResolved() = runTest {
        collect(mutableListOf())
        val listener = shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single()
        listOf("a", "b").forEach { listener.onServiceFound(info(it)) }
        listener.onServiceLost(info("b"))
        listener.onServiceFound(info("c"))
        runCurrent()
        shadowOf(manager).getResolveListeners(info("a")).orEmpty().single().onServiceResolved(info("a", "192.168.1.10"))
        runCurrent()
        assertEquals(emptyList<Any>(), shadowOf(manager).getResolveListeners(info("b")).orEmpty())
        assertEquals(1, shadowOf(manager).getResolveListeners(info("c")).orEmpty().size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [33])
    @Test fun ignoresAResolveFromBeforeTheServiceWasLost() = runTest {
        val seen = mutableListOf<List<NearbyServer>>()
        collect(seen)
        val listener = shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single()
        listener.onServiceFound(info("a"))
        runCurrent()
        val early = shadowOf(manager).getResolveListeners(info("a")).orEmpty().single()
        listener.onServiceLost(info("a"))
        listener.onServiceFound(info("a"))
        runCurrent()
        early.onServiceResolved(info("a", "192.168.1.10"))
        runCurrent()
        assertEquals(emptyList<NearbyServer>(), seen.last())
        shadowOf(manager).getResolveListeners(info("a")).orEmpty().last().onServiceResolved(info("a", "192.168.1.11"))
        runCurrent()
        assertEquals(listOf("https://192.168.1.11:6684"), seen.last().map { it.url })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [34])
    @Test fun retriesAFailedRegistration() = runTest {
        val seen = mutableListOf<List<NearbyServer>>()
        collect(seen)
        shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single().onServiceFound(info("a"))
        runCurrent()
        val first = shadowOf(manager).getServiceInfoCallbacks(info("a")).orEmpty().single()
        first.onServiceInfoCallbackRegistrationFailed(NsdManager.FAILURE_INTERNAL_ERROR)
        advanceTimeBy(1_000)
        runCurrent()
        val retry = shadowOf(manager).getServiceInfoCallbacks(info("a")).orEmpty().last()
        assertNotSame(first, retry)
        // The first callback is no longer the current one, so its repeated failure changes nothing.
        first.onServiceInfoCallbackRegistrationFailed(NsdManager.FAILURE_INTERNAL_ERROR)
        retry.onServiceUpdated(info("a", "192.168.1.10"))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("https://192.168.1.10:6684"), seen.last().map { it.url })
        assertSame(retry, shadowOf(manager).getServiceInfoCallbacks(info("a")).orEmpty().last())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Config(sdk = [34])
    @Test fun unregistersServiceCallbacksOnCancel() = runTest {
        val job = collect(mutableListOf())
        shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty().single().onServiceFound(info("a"))
        runCurrent()
        assertEquals(1, shadowOf(manager).getServiceInfoCallbacks(info("a")).orEmpty().size)

        job.cancel()
        runCurrent()
        assertEquals(emptyList<Any>(), shadowOf(manager).getServiceInfoCallbacks(info("a")).orEmpty())
        assertEquals(emptyList<Any>(), shadowOf(manager).getDiscoveryListeners(SERVICE_TYPE).orEmpty())
    }
}
