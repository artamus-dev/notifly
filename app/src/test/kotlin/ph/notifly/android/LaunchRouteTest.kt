package ph.notifly.android

import androidx.lifecycle.SavedStateHandle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class LaunchRouteTest {
    @Test fun pendingRouteSurvivesRecreationAndOnlyItsOwnHandlingClearsIt() {
        val saved = SavedStateHandle()
        LaunchViewModel(saved).openRoute("edit/0")
        val model = LaunchViewModel(saved)
        assertEquals("edit/0", model.launchRoute.value)
        model.openRoute("transactions?filter=review")
        model.clearRoute("edit/0")
        assertEquals("transactions?filter=review", model.launchRoute.value)
        model.clearRoute("transactions?filter=review")
        assertNull(model.launchRoute.value)
    }
}
