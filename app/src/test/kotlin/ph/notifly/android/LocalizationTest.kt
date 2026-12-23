package ph.notifly.android

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import ph.notifly.android.service.BillReminderService
import ph.notifly.android.service.NotificationChannelType
import ph.notifly.android.service.createNotificationChannels
import ph.notifly.android.widget.dueText
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalizationTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val today = LocalDate(2026, 12, 20)

    /** Translatable resources flattened to `kind:name[:quantity]` → text. */
    private fun entries(folder: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement
        val out = linkedMapOf<String, String>()
        for (i in 0 until root.childNodes.length) {
            val node = root.childNodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            if (node.getAttribute("translatable") == "false") continue
            when (node.tagName) {
                "string" -> out["string:$name"] = node.textContent
                "plurals" -> node.getElementsByTagName("item").let { items ->
                    for (j in 0 until items.length) (items.item(j) as Element).let { out["plurals:$name:${it.getAttribute("quantity")}"] = it.textContent }
                }
                else -> error("Unexpected <${node.tagName}> in $folder")
            }
        }
        return out
    }

    private fun specifiers(text: String) = Regex("%(\\d+\\$)?[a-z]").findAll(text).map { it.value }.sorted().toList()

    @Test fun filipinoMatchesEnglishKeysAndPlaceholders() {
        val english = entries("values")
        val filipino = entries("values-fil")
        assertEquals(english.keys, filipino.keys, "values-fil must define exactly the translatable keys in values")
        english.forEach { (key, text) ->
            assertEquals(specifiers(text), specifiers(filipino.getValue(key)), "Placeholders differ for $key")
            assertTrue(filipino.getValue(key).isNotBlank(), "Blank Filipino text for $key")
            // Filipino `one` covers 1, 2, 3, 5…, so a quantity form must not assume exactly one.
            if (key.startsWith("plurals:")) assertTrue("%1\$d" in text && "%1\$d" in filipino.getValue(key), "$key must print its count")
        }
    }

    @Test fun englishKeepsPunctuation() {
        assertEquals("Weekly backup didn't run", context.getString(R.string.scheduled_backup_title))
        assertEquals("Couldn't load widget settings. Try again.", context.getString(R.string.widget_setup_failed))
        assertEquals("Notifly · Open app to view", context.getString(R.string.widget_private_strip))
        assertEquals("Reading image…", context.getString(R.string.share_reading))
        assertEquals("Overdue · 1 day", dueText(context, LocalDate(2026, 12, 19), today))
        assertEquals("Overdue · 2 days", dueText(context, LocalDate(2026, 12, 18), today))
    }

    @Test fun filipinoRenamesChannelsAndTranslatesNotificationsAndWidgetText() {
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        createNotificationChannels(context)
        RuntimeEnvironment.setQualifiers("+fil")
        assertTrue(BillReminderService.sendTestReminder(context))
        assertEquals("Mga paalala sa goal", manager.getNotificationChannel(NotificationChannelType.GOAL.id).name.toString())
        val posted = manager.activeNotifications.single().notification
        assertEquals("Test na paalala", posted.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Test na paalala", posted.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Overdue · 3 araw", dueText(context, LocalDate(2026, 12, 17), today))
    }
}
