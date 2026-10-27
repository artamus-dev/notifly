package ph.notifly.ui

import android.content.pm.ApplicationInfo
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

private class ProtectedWindowCallback(private val delegate: Window.Callback) : Window.Callback by delegate {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0) return false
        return delegate.dispatchTouchEvent(event)
    }
}

/**
 * Whether windows block screenshots and screen recording. The app lock (PIN, and biometrics which require one) is what
 * makes the data private, so with no lock windows stay capturable. Starts true so an unread lock setting fails safe.
 */
object ScreenCaptureGuard {
    @Volatile var required = true
}

fun protectFinancialWindow(window: Window) {
    // Debuggable builds stay capturable so screenshots and screen recordings can verify layouts; release builds only when the app lock is on.
    if (window.context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 && ScreenCaptureGuard.required) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
    // FLAG_SECURE does not stop accessibility services; only declared accessibility tools (e.g. TalkBack) may read these views.
    if (Build.VERSION.SDK_INT >= 34) window.decorView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    window.decorView.filterTouchesWhenObscured = true
    val callback = window.callback
    if (callback != null && callback !is ProtectedWindowCallback) window.callback = ProtectedWindowCallback(callback)
}

@Composable
actual fun ProtectSensitiveWindow() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        window?.let(::protectFinancialWindow)
        onDispose { /* The dialog remains protected until its window is destroyed. */ }
    }
}
