package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class UtilizationLevelTest {
    @Test fun thresholdsAreInclusiveAt30_50And75Percent() {
        assertEquals(UtilizationLevel.NORMAL, utilizationLevel(29))
        assertEquals(UtilizationLevel.ATTENTION, utilizationLevel(30))
        assertEquals(UtilizationLevel.ATTENTION, utilizationLevel(49))
        assertEquals(UtilizationLevel.WARNING, utilizationLevel(50))
        assertEquals(UtilizationLevel.WARNING, utilizationLevel(74))
        assertEquals(UtilizationLevel.ALERT, utilizationLevel(75))
    }
}
