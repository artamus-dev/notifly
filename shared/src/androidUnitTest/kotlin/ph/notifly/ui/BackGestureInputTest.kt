package ph.notifly.ui

import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import kotlin.test.Test

class BackGestureInputTest {
    // The system keeps sending back-gesture frames after a window's input is removed mid-gesture.
    @Test fun progressAfterInputRemovedMidGestureIsIgnored() {
        val dispatcher = NavigationEventDispatcher()
        val input = DirectNavigationEventInput()
        dispatcher.addInput(input)
        input.backStarted(NavigationEvent(progress = 0.1f))
        dispatcher.removeInput(input)

        input.backProgressed(NavigationEvent(progress = 0.05f))
        input.backCancelled()
    }
}
