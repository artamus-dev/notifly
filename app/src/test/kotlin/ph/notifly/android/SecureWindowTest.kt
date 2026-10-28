package ph.notifly.android

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import ph.notifly.data.local.AppPreferences
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SecureWindowTest {
    @Test fun secureWindowsRejectBothKindsOfObscuredTouches() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        org.robolectric.Shadows.shadowOf(controller.get().application).grantPermissions(android.Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val window = controller.get().window
        val original = window.callback
        var delivered = 0
        window.callback = object : Window.Callback by original {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean { delivered++; return true }
        }
        val info = window.context.applicationInfo
        info.flags = info.flags or ApplicationInfo.FLAG_DEBUGGABLE
        window.protectFinancialData()
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        info.flags = info.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        window.protectFinancialData()
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        ph.notifly.ui.ScreenCaptureGuard.required = false
        window.protectFinancialData()
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE, "no app lock means no screenshot block")
        ph.notifly.ui.ScreenCaptureGuard.required = true
        window.protectFinancialData()
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        // AUTO also counts filterTouchesWhenObscured as sensitive; clear it so only the explicit flag is checked.
        window.decorView.filterTouchesWhenObscured = false
        assertTrue(window.decorView.isAccessibilityDataSensitive)
        window.decorView.filterTouchesWhenObscured = true
        fun event(flags: Int) = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }),
            arrayOf(MotionEvent.PointerCoords().apply { x = 1f; y = 1f; pressure = 1f; size = 1f }),
            0, 0, 1f, 1f, 0, 0, 0, flags)
        for (flags in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) {
            val obscured = event(flags)
            assertFalse(window.callback.dispatchTouchEvent(obscured))
            obscured.recycle()
        }
        assertEquals(0, delivered)
        val normal = event(0)
        assertTrue(window.callback.dispatchTouchEvent(normal))
        assertEquals(1, delivered)
        normal.recycle()
        controller.destroy()
    }

    @Test fun lockFollowingWindowsBlockScreenshotsOnlyWhileAPinMayBeSet() {
        val state = MutableStateFlow(emptyPreferences())
        val preferences = AppPreferences(object : DataStore<Preferences> {
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        })
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        shadowOf(controller.get().application).grantPermissions(android.Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val window = controller.get().window
        val info = window.context.applicationInfo
        info.flags = info.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        fun secure(): Boolean { shadowOf(Looper.getMainLooper()).idle(); return window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }
        try {
            controller.get().protectFinancialDataFollowingLock(preferences)
            assertFalse(secure(), "no PIN")
            state.value = preferencesOf(stringPreferencesKey("pin_hash") to "AA==", stringPreferencesKey("pin_salt") to "AA==")
            assertTrue(secure(), "PIN set")
            state.value = preferencesOf(stringPreferencesKey("pin_hash") to "AA==")
            assertTrue(secure(), "unreadable lock stays secure")
            state.value = emptyPreferences()
            assertFalse(secure(), "PIN cleared")
        } finally {
            controller.destroy()
            ph.notifly.ui.ScreenCaptureGuard.required = true
        }
    }
}
