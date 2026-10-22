package ph.notifly.android

import android.app.Application
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** androidx.biometric shows an AppCompat AlertDialog on API 26-27, which throws on a non-AppCompat theme. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class AppCompatDialogThemeTest {
    @Test fun appCompatAlertDialogShowsOnAppTheme() {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Application>(), R.style.Theme_Notifly)
        val dialog = AlertDialog.Builder(context).setTitle("Unlock Notifly").setNegativeButton("Use PIN", null).create()
        dialog.show()
        assertTrue(dialog.isShowing)
        dialog.dismiss()
    }
}
