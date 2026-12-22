package ph.notifly.android

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import ph.notifly.data.local.Appearance
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class ShortcutsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** The system parses these intents without the app's resources, so a "@string" package or class would open nothing. */
    @Test fun everyBuildTypeOpensItsOwnTrampolineOnAnAllowedRoute() {
        for ((buildType, packageName) in listOf("main" to "ph.notifly.android", "debug" to "ph.notifly.android.debug")) {
            val intents = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File("src/$buildType/res/xml/shortcuts.xml")).getElementsByTagName("intent")
            val routes = (0 until intents.length).map { index ->
                val intent = intents.item(index) as Element
                assertEquals(packageName, intent.getAttribute("android:targetPackage"))
                assertEquals(ShortcutActivity::class.java.name, intent.getAttribute("android:targetClass"))
                val extra = intent.getElementsByTagName("extra").item(0) as Element
                assertEquals(MainActivity.EXTRA_ROUTE, extra.getAttribute("android:name"))
                extra.getAttribute("android:value")
            }
            assertEquals(listOf("edit/0", "transactions?filter=review"), routes)
            routes.forEach { assertEquals(it, safeLaunchRoute(it)) }
        }
        assertEquals("ph.notifly.android.debug", context.packageName)
    }

    @Test fun everyLauncherIconCarriesTheShortcuts() {
        for (palette in NotiflyPalette.entries) for (mode in ThemeMode.entries) {
            val alias = ComponentName(context.packageName, launcherAlias(Appearance(palette, mode)))
            val info = context.packageManager.getActivityInfo(alias, PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS)
            assertEquals(R.xml.shortcuts, info.metaData.getInt("android.app.shortcuts"), alias.className)
        }
    }

    @Test fun trampolineForwardsTheRouteWithoutClearingTheOpenTask() {
        val activity = Robolectric.buildActivity(ShortcutActivity::class.java,
            Intent().putExtra(MainActivity.EXTRA_ROUTE, "edit/0")).create().get()
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(ComponentName(context, MainActivity::class.java), started.component)
        assertEquals("edit/0", started.getStringExtra(MainActivity.EXTRA_ROUTE))
        assertEquals(0, started.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertTrue(activity.isFinishing)
        assertFalse(context.packageManager.getActivityInfo(ComponentName(context, ShortcutActivity::class.java), 0).exported)
    }
}
