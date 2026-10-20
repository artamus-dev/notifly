package ph.notifly.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StickyActionsTest {
    @Test
    fun noTopBarActionNeverMoves() {
        assertFalse(stickyActionToTopBar(false, 100.dp))
    }

    @Test
    fun anUnmeasuredDestinationKeepsTheBar() {
        assertFalse(stickyActionToTopBar(true, Dp.Unspecified))
    }

    @Test
    fun aShortDestinationMovesTheActionToTheTopBar() {
        assertTrue(stickyActionToTopBar(true, 399.dp))
        assertTrue(stickyActionToTopBar(true, 100.dp))
    }

    @Test
    fun aKeyboardFillingTheWindowStillMovesTheAction() {
        assertTrue(stickyActionToTopBar(true, 0.dp))
    }

    @Test
    fun aTallDestinationKeepsTheStickyBar() {
        assertFalse(stickyActionToTopBar(true, 400.dp))
        assertFalse(stickyActionToTopBar(true, 401.dp))
        assertFalse(stickyActionToTopBar(true, 1200.dp))
    }
}
