package ph.notifly.android.widget

import kotlin.test.Test
import kotlin.test.assertEquals

class GoalWidgetTest {
    @Test fun smallCoversAreNotScaled() = assertEquals(1, coverSampleSize(300, 200))

    @Test fun longestSideFitsTheLimit() {
        assertEquals(2, coverSampleSize(301, 10))
        assertEquals(4, coverSampleSize(1200, 900))
        assertEquals(16, coverSampleSize(4032, 3024))
    }

    @Test fun emptyBoundsStayAtOne() = assertEquals(1, coverSampleSize(0, 0))
}
