package ph.notifly.data.catalog

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import notifly.shared.generated.resources.Res
import org.json.JSONArray
import org.json.JSONObject
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.CatalogAccount
import ph.notifly.domain.model.CatalogApp
import ph.notifly.domain.repository.AppCatalogRepository
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only the packaged bank and wallet catalog can qualify a source for notification confirmation. */
suspend fun trustedFinancePackage(packageName: String): Boolean {
    val bundled = Res.readBytes("files/app_catalog.json").decodeToString()
    return AndroidAppCatalog.parse(bundled).any { app ->
        app.packageName == packageName && app.accounts.any { it.type == AccountType.BANK || it.type == AccountType.WALLET }
    }
}

/**
 * Known finance apps: the cached remote copy if it parses, else the bundled file. The remote copy is untrusted,
 * so it is size- and schema-capped and only suggests; creating accounts always needs the user's confirmation.
 * The fetch is a bare GET that sends no user data, and bodies are never logged.
 */
class AndroidAppCatalog(
    context: Context,
    private val url: String = CATALOG_URL,
    private val now: () -> Long = System::currentTimeMillis,
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
    private val bundled: suspend () -> String = { Res.readBytes("files/app_catalog.json").decodeToString() },
) : AppCatalogRepository {
    private val cache = File(context.filesDir, "app_catalog.json")
    private val catalog = MutableStateFlow<List<CatalogApp>>(emptyList())
    private var loaded = false
    private val refreshing = Mutex()

    override fun observe(): StateFlow<List<CatalogApp>> = catalog.asStateFlow()

    override suspend fun refresh() = withContext(Dispatchers.IO) { refreshing.withLock { fetchIfStale() } }

    private suspend fun fetchIfStale() {
        if (!loaded) { catalog.value = load(); loaded = true }
        if (cache.exists() && now() - cache.lastModified() < DAY_MS) return
        val text = download() ?: return
        val apps = try { parse(text) } catch (_: Exception) { return }
        if (apps.isEmpty()) return
        val temp = File(cache.parentFile, "app_catalog.json.part")
        temp.writeText(text)
        Files.move(temp.toPath(), cache.toPath(), StandardCopyOption.REPLACE_EXISTING)
        catalog.value = apps
    }

    private suspend fun load(): List<CatalogApp> {
        runCatching { if (cache.length() <= MAX_BYTES) parse(cache.readText()).takeIf { it.isNotEmpty() } else null }
            .getOrNull()?.let { return it }
        return parse(bundled())
    }

    private fun download(): String? {
        if (!url.startsWith("https://")) return null
        return try {
            val connection = open(url)
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                if (connection.responseCode != 200) return null
                val bytes = connection.inputStream.use { it.readUpTo(MAX_BYTES + 1) }
                if (bytes.size > MAX_BYTES) null else bytes.decodeToString()
            } finally { connection.disconnect() }
        } catch (_: java.io.IOException) { null }
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        const val CATALOG_URL = "https://raw.githubusercontent.com/kryoware/notifly/master/shared/src/commonMain/composeResources/files/app_catalog.json"
        const val MAX_BYTES = 64 * 1024
        const val MAX_APPS = 300
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val TIMEOUT_MS = 10_000
        private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        /**
         * Drops invalid entries.
         * @throws IllegalArgumentException if the text is oversized or the version is not 1.
         * @throws org.json.JSONException if the JSON is structurally invalid.
         */
        fun parse(text: String): List<CatalogApp> {
            require(text.length <= MAX_BYTES) { "Catalog too large." }
            val root = JSONObject(text)
            require(root.optInt("version") == 1) { "Unsupported catalog version." }
            val list = root.optJSONArray("apps") ?: return emptyList()
            val apps = LinkedHashMap<String, CatalogApp>()
            for (i in 0 until minOf(list.length(), MAX_APPS)) {
                val entry = list.optJSONObject(i) ?: continue
                val pkg = entry.optString("package").takeIf { PACKAGE.matches(it) } ?: continue
                val label = cleaned(entry.optString("label")) ?: continue
                if (pkg !in apps) apps[pkg] = CatalogApp(pkg, label, accounts(entry.optJSONArray("accounts")))
            }
            return apps.values.toList()
        }

        private fun cleaned(value: String) = value.trim().takeIf { it.isNotEmpty() && it.length <= 40 }

        private fun accounts(list: JSONArray?): List<CatalogAccount> {
            val result = LinkedHashMap<AccountType, CatalogAccount>()
            for (i in 0 until (list?.length() ?: 0)) {
                val entry = list?.optJSONObject(i) ?: continue
                val type = AccountType.entries.find { it.name == entry.optString("type") } ?: continue
                val name = cleaned(entry.optString("name")) ?: continue
                if (type !in result) result[type] = CatalogAccount(type, name, entry.optBoolean("primary"), entry.optBoolean("freeTransfer"))
            }
            return result.values.toList()
        }
    }
}
