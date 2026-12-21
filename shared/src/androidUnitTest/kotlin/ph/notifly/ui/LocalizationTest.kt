package ph.notifly.ui

import kotlinx.coroutines.runBlocking
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getStringArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalizationTest {
    private val resources = File("src/commonMain/composeResources")

    /** Every resource flattened to `kind:name[:item]` → text, so both locales compare entry by entry. */
    private fun entries(folder: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resources, "$folder/strings.xml"))
        val root = doc.documentElement
        val out = linkedMapOf<String, String>()
        for (i in 0 until root.childNodes.length) {
            val node = root.childNodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            val items = node.getElementsByTagName("item")
            when (node.tagName) {
                "string" -> out["string:$name"] = node.textContent
                "plurals" -> for (j in 0 until items.length) (items.item(j) as Element).let { out["plurals:$name:${it.getAttribute("quantity")}"] = it.textContent }
                "string-array" -> for (j in 0 until items.length) out["array:$name:$j"] = items.item(j).textContent
                else -> error("Unexpected <${node.tagName}> in $folder")
            }
        }
        return out
    }

    private fun specifiers(text: String) = Regex("%(\\d+\\$)?[a-z]").findAll(text).map { it.value }.sorted().toList()

    @Test fun filipinoMatchesEnglishKeysAndPlaceholders() {
        val english = entries("values")
        val filipino = entries("values-fil")
        assertEquals(english.keys, filipino.keys, "values-fil must define exactly the keys in values")
        english.forEach { (key, text) ->
            assertEquals(specifiers(text), specifiers(filipino.getValue(key)), "Placeholders differ for $key")
            assertTrue(filipino.getValue(key).isNotBlank(), "Blank Filipino text for $key")
        }
        // Filipino `one` covers 1, 2, 3, 5…, so a quantity form must not assume exactly one.
        english.keys.filter { it.startsWith("plurals:") && it.endsWith(":one") }.forEach { key ->
            assertTrue("%1\$d" in english.getValue(key) && "%1\$d" in filipino.getValue(key), "$key must print its count")
        }
    }

    @Test fun englishKeepsPunctuation() = runBlocking {
        assertEquals("You're all set. Anything you skipped waits below if you change your mind.", getString(Res.string.setup_settled_body))
        assertEquals("Open Look & feel", getString(Res.string.setup_look_action))
        assertEquals("To send a report, turn on \u201cSend crash reports\u201d in Settings.", getString(Res.string.bug_enable))
        assertEquals("All set", getString(Res.string.setup_all_set))
        assertEquals("Confirm 1 transaction?", getPluralString(Res.plurals.review_batch_title, 1, 1))
        assertEquals("Confirm 2 transactions?", getPluralString(Res.plurals.review_batch_title, 2, 2))
        assertEquals("Jan", getStringArray(Res.array.month_short).first())
    }

    @Test @Config(qualifiers = "fil") fun filipinoResolvesWithPluralsAndMonths() = runBlocking {
        assertEquals("Ayos na lahat", getString(Res.string.setup_all_set))
        assertEquals("I-confirm ang 2 transaction?", getPluralString(Res.plurals.review_batch_title, 2, 2))
        assertEquals("I-confirm ang 4 transaction?", getPluralString(Res.plurals.review_batch_title, 4, 4))
        assertEquals(listOf("Ene", "Dis"), getStringArray(Res.array.month_short).let { listOf(it.first(), it.last()) })
    }

    @Test @Config(qualifiers = "fr") fun unsupportedLocaleFallsBackToEnglish() = runBlocking {
        assertEquals("All set", getString(Res.string.setup_all_set))
    }
}
