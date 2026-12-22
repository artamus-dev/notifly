package ph.notifly.data.local

import android.net.Network
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal data class ServerProbe(val fingerprint: String, val serverId: String, val name: String)
internal class ServerPinMismatch : CertificateException("Server certificate does not match pin")

internal fun spkiFingerprint(cert: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02X".format(it) }

internal class PinnedTrustManager(private val pin: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty()) throw CertificateException("Empty certificate chain")
        val actual = spkiFingerprint(chain[0]).toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(actual, pin.toByteArray(Charsets.UTF_8))) throw ServerPinMismatch()
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates are not supported")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

internal class ServerHttp(
    private val openConnection: (URL, Network?) -> HttpsURLConnection = { url, network ->
        (network?.openConnection(url) ?: url.openConnection()) as HttpsURLConnection
    },
) {
    fun normalizeUrl(input: String): String {
        val uri = try { java.net.URI(input.trim()) } catch (_: Exception) { throw IllegalArgumentException("Invalid server URL") }
        val host = (uri.host ?: throw IllegalArgumentException("Invalid server URL")).removeSurrounding("[", "]")
        require(uri.scheme?.lowercase() == "https") { "Invalid server URL" }
        require(uri.port == -1 || uri.port in 1..65535) { "Invalid server port" }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null && (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")) { "Invalid server URL" }
        return "https://${if (host.contains(':')) "[$host]" else host}${if (uri.port == -1) "" else ":${uri.port}"}"
    }

    fun probe(baseUrl: String): ServerProbe {
        var leaf: X509Certificate? = null
        // Accepting any chain is safe here: nothing secret is sent and the user must confirm the fingerprint before pairing.
        val recorder = object : X509TrustManager {
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                leaf = chain?.firstOrNull() ?: throw CertificateException("Empty certificate chain")
            }
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client certificates are not supported")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val json = send(baseUrl, "/api/discovery", recorder, null, null)
        val cert = leaf ?: throw IOException("No server certificate")
        return ServerProbe(spkiFingerprint(cert), json.getString("serverId"), json.getString("name"))
    }

    fun request(baseUrl: String, path: String, pin: String, token: String? = null, body: JSONObject? = null, network: Network? = null): JSONObject =
        send(baseUrl, path, PinnedTrustManager(pin), token, body, network)

    private fun send(baseUrl: String, path: String, trustManager: X509TrustManager, token: String?, body: JSONObject?, network: Network? = null): JSONObject {
        require(path in allowedPaths || feedPage.matches(path)) { "Unsupported server path" }
        val url = URL(normalizeUrl(baseUrl) + path)
        val connection = openConnection(url, network)
        try {
            connection.sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustManager), null) }.socketFactory
            // Identity is the SPKI pin; LAN IPs change and the cert has no stable SAN.
            connection.hostnameVerifier = HostnameVerifier { _, _ -> true }
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status !in 200..299 || (path in uploads && status != 200)) throw ServerHttpException(status)
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_RESPONSE) throw IOException("Response too large")
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            return JSONObject(String(bytes, Charsets.UTF_8))
        } finally { connection.disconnect() }
    }

    private companion object {
        const val MAX_RESPONSE = 1024 * 1024
        val allowedPaths = setOf("/api/discovery", "/api/v1/devices", "/api/v1/devices/me", "/api/v1/sync/changes", TwoWayProtocol.CHANGES)
        val uploads = setOf("/api/v1/sync/changes", TwoWayProtocol.CHANGES)
        val feedPage = Regex("/api/v3/sync/changes\\?after=\\d{1,16}&limit=\\d{1,3}")
    }
}

internal class ServerHttpException(val status: Int) : IOException("Server rejected the request")
