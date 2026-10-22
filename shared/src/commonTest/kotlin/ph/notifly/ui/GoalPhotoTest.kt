package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class GoalPhotoTest {
    @Test fun imagesWithinTheLimitKeepTheirSize() {
        assertEquals(300 to 200, scaledSize(300, 200, GOAL_PHOTO_MAX_SIDE))
        assertEquals(720 to 720, scaledSize(720, 720, GOAL_PHOTO_MAX_SIDE))
    }

    @Test fun longestSideIsFittedAndAspectKept() {
        assertEquals(720 to 405, scaledSize(3200, 1800, GOAL_PHOTO_MAX_SIDE))
        assertEquals(405 to 720, scaledSize(1800, 3200, GOAL_PHOTO_MAX_SIDE))
        assertEquals(720 to 480, scaledSize(4000, 2667, GOAL_PHOTO_MAX_SIDE))
    }

    @Test fun extremeAspectRatioNeverCollapsesToZero() {
        assertEquals(720 to 1, scaledSize(10_000, 1, GOAL_PHOTO_MAX_SIDE))
    }
}
