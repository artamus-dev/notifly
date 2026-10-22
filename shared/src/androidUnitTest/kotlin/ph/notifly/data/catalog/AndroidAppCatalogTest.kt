package ph.notifly.data.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.domain.model.AccountType
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAppCatalogTest {
    private val bundledText = File("src/commonMain/composeResources/files/app_catalog.json").readText()

    private fun serving(body: String, code: Int = 200) = { _: String ->
        object : HttpURLConnection(URL("https://example.test/catalog")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = code
            override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray())
        } as HttpURLConnection
    }

    private fun catalog(open: (String) -> HttpURLConnection, now: () -> Long = { 10L * 24 * 60 * 60 * 1000 }): Pair<AndroidAppCatalog, File> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = File(context.filesDir, "app_catalog.json").also { it.delete() }
        return AndroidAppCatalog(context, now = now, open = open, bundled = { bundledText }) to cache
    }

    @Test fun bundledFileParsesAndEveryEntryIsValid() {
        val raw = org.json.JSONObject(bundledText).getJSONArray("apps")
        val apps = AndroidAppCatalog.parse(bundledText)
        assertEquals(raw.length(), apps.size)
        assertEquals(raw.length(), apps.map { it.packageName }.toSet().size)
        assertTrue(apps.any { it.finance } && apps.any { !it.finance })
        for (i in 0 until raw.length()) {
            val accounts = raw.getJSONObject(i).optJSONArray("accounts") ?: continue
            assertEquals(accounts.length(), apps[i].accounts.size, apps[i].packageName)
            assertTrue(apps[i].accounts.count { it.primary } <= 1, apps[i].packageName)
        }
    }

    @Test fun invalidEntriesAreDroppedAndValidOnesKept() {
        val apps = AndroidAppCatalog.parse("""{"version":1,"apps":[
            {"package":"bad package","label":"A"},
            {"package":"nodots","label":"B"},
            {"package":"ph.test.blank","label":"  "},
            {"package":"ph.test.long","label":"${"x".repeat(41)}"},
            {"package":"ph.test.ok","label":" Ok ","accounts":[
              {"type":"WALLET","name":"One","freeTransfer":true},{"type":"WALLET","name":"Duplicate type"},
              {"type":"CRYPTO","name":"Unknown type"},{"type":"BANK","name":"  "},{"type":"CARD","name":"Card"}]},
            {"package":"ph.test.ok","label":"Duplicate package"}]}""")
        val app = apps.single()
        assertEquals("ph.test.ok", app.packageName)
        assertEquals("Ok", app.label)
        assertEquals(listOf(AccountType.WALLET to "One", AccountType.CARD to "Card"), app.accounts.map { it.type to it.name })
        assertEquals(listOf(true, false), app.accounts.map { it.freeTransfer })
    }

    @Test fun oversizedWrongVersionAndBrokenJsonAreRejected() {
        assertFailsWith<IllegalArgumentException> { AndroidAppCatalog.parse(""" {"version":1,"apps":[]}""" + " ".repeat(AndroidAppCatalog.MAX_BYTES)) }
        assertFailsWith<IllegalArgumentException> { AndroidAppCatalog.parse("""{"version":2,"apps":[]}""") }
        assertFailsWith<org.json.JSONException> { AndroidAppCatalog.parse("{not json") }
    }

    @Test fun appCountIsCapped() {
        val many = (0 until AndroidAppCatalog.MAX_APPS + 20).joinToString(",") { """{"package":"ph.test.a$it","label":"A"}""" }
        assertEquals(AndroidAppCatalog.MAX_APPS, AndroidAppCatalog.parse("""{"version":1,"apps":[$many]}""").size)
    }

    @Test fun badRemoteLeavesTheCacheUntouchedAndKeepsTheBundledList() = runBlocking {
        val (repository, cache) = catalog(serving("""{"version":1,"apps":[{"package":"bad"}]}"""))
        repository.refresh()
        assertTrue(!cache.exists())
        assertEquals(AndroidAppCatalog.parse(bundledText), repository.observe().value)
        val (broken, brokenCache) = catalog(serving("{not json"))
        broken.refresh()
        assertTrue(!brokenCache.exists())
        val (failing, failingCache) = catalog(serving("", code = 500))
        failing.refresh()
        assertTrue(!failingCache.exists())
        assertEquals(AndroidAppCatalog.parse(bundledText), failing.observe().value)
    }

    @Test fun goodRemoteIsCachedAndEmitted() = runBlocking {
        val remote = """{"version":1,"apps":[{"package":"ph.test.new","label":"New","accounts":[{"type":"BANK","name":"New"}]}]}"""
        val (repository, cache) = catalog(serving(remote))
        repository.refresh()
        assertEquals(remote, cache.readText())
        assertEquals(listOf("ph.test.new"), repository.observe().value.map { it.packageName })
    }

    @Test fun aFreshCacheSkipsTheFetch() = runBlocking {
        var fetches = 0
        val (repository, cache) = catalog({ fetches++; serving("{}")(it) }, now = { 5_000L })
        cache.writeText(bundledText)
        cache.setLastModified(4_000L)
        repository.refresh()
        assertEquals(0, fetches)
    }
}
