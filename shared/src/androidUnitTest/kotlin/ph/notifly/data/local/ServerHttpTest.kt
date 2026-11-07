package ph.notifly.data.local

import java.io.ByteArrayInputStream
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerHttpTest {
    private val client = ServerHttp()

    private val vectorPem = """
        -----BEGIN CERTIFICATE-----
        MIIBkzCCATmgAwIBAgIUdCSQ4Mb/hHcyKOh2oUD7huV1tikwCgYIKoZIzj0EAwIw
        HjEcMBoGA1UEAwwTbm90aWZseS10ZXN0LXZlY3RvcjAgFw0yNjExMDYxOTQ0Mjda
        GA8yMTI2MTAxMzE5NDQyN1owHjEcMBoGA1UEAwwTbm90aWZseS10ZXN0LXZlY3Rv
        cjBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABE44i5fYtJ1DMqX9g1cFr83k1kH6
        0wyJ16wdQDdZMOTVmSGLxfQiyuWrjFxiMOpuvhygR6weu/a1BlxjjqPC7oGjUzBR
        MB0GA1UdDgQWBBTCcbGdb1PZSC/m+ibHYVOff09jpTAfBgNVHSMEGDAWgBTCcbGd
        b1PZSC/m+ibHYVOff09jpTAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0gA
        MEUCIQDumTupXetHgUakYEyeUdprIvP1czbCQduJRIt1oo9YKgIgBI5FShiU6ggF
        pEpzG9tRahsdJqgNBcGkm1t/2cULCoA=
        -----END CERTIFICATE-----
    """.trimIndent()

    private val vectorFingerprint = "C721943316188673A89E1E29A362114C97B9C56675518E0A137559ABB5EE63EC"

    private fun vectorCert(): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(vectorPem.toByteArray())) as X509Certificate

    @Test fun normalizesHttpsOrigins() {
        assertEquals("https://10.0.2.2:6684", client.normalizeUrl("https://10.0.2.2:6684/"))
        assertEquals("https://[::1]:6684", client.normalizeUrl("https://[::1]:6684"))
        assertEquals("https://notifly.local", client.normalizeUrl("https://notifly.local"))
    }

    @Test fun rejectsPlainHttpAndNonOriginUrls() {
        listOf(
            "http://192.168.1.4", "https://user@192.168.1.4", "https://192.168.1.4/path",
            "https://192.168.1.4/?secret=x", "https://192.168.1.4/#fragment", "https://192.168.1.4:70000",
        ).forEach { assertThrows(IllegalArgumentException::class.java) { client.normalizeUrl(it) } }
    }

    @Test fun spkiFingerprintMatchesSharedVector() {
        assertEquals(vectorFingerprint, spkiFingerprint(vectorCert()))
    }

    @Test fun pinnedTrustManagerChecksPin() {
        val cert = vectorCert()
        PinnedTrustManager(vectorFingerprint).checkServerTrusted(arrayOf(cert), "ECDHE_ECDSA")
        assertThrows(CertificateException::class.java) {
            PinnedTrustManager("0".repeat(64)).checkServerTrusted(arrayOf(cert), "ECDHE_ECDSA")
        }
        assertThrows(CertificateException::class.java) {
            PinnedTrustManager(vectorFingerprint).checkServerTrusted(emptyArray(), "ECDHE_ECDSA")
        }
    }
}
