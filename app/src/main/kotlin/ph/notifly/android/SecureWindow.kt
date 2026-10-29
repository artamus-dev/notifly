package ph.notifly.android

import android.view.Window
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ph.notifly.data.local.AppPreferences

internal fun Window.protectFinancialData() = ph.notifly.ui.protectFinancialWindow(this)

/** Protects the window now and re-applies whenever the app lock changes: screenshots are blocked only while it is on. */
internal fun ComponentActivity.protectFinancialDataFollowingLock(preferences: AppPreferences) {
    window.protectFinancialData()
    lifecycleScope.launch {
        preferences.pinSet.collect {
            ph.notifly.ui.ScreenCaptureGuard.required = it
            window.protectFinancialData()
        }
    }
}
