package ph.notifly.ui

import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FoldableRegionTest {
    private fun hinge(
        left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0,
        flat: Boolean = false, vertical: Boolean = true, separating: Boolean = true, occluding: Boolean = true,
    ) = HingeInfo(
        bounds = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
        isFlat = flat, isVertical = vertical, isSeparating = separating, isOccluding = occluding,
    )

    @Test
    fun sheetMovesFromWindowCentreToTheWholeHalfHoldingItsScreen() {
        val halves = usableRegions(2076, 2152, listOf(hinge(1038, 0, 1038, 2152)))
        val right = anchorRegion(Rect(1077f, 300f, 2000f, 2000f), halves)
        assertEquals(Rect(1038f, 0f, 2076f, 2152f), right)
        assertEquals(519f, sheetShift(2076, right!!))
        // A pane mostly left of the hinge keeps its sheet on the left.
        assertEquals(Rect(0f, 0f, 1038f, 2152f), anchorRegion(Rect(200f, 0f, 1100f, 2152f), halves))
    }

    @Test
    fun noSheetMoveWithoutASplitOrAnAnchor() {
        assertEquals(null, anchorRegion(Rect(0f, 0f, 2076f, 2152f), usableRegions(2076, 2152, emptyList())))
        assertEquals(null, anchorRegion(Rect.Zero, usableRegions(2076, 2152, listOf(hinge(1038, 0, 1038, 2152)))))
    }

    @Test
    fun wholeWindowWithoutHinge() {
        assertEquals(listOf(RegionBounds(0, 0, 1280, 800)), usableRegions(1280, 800, emptyList()))
    }

    @Test
    fun flatNonSeparatingFoldIsOneScreen() {
        assertEquals(listOf(RegionBounds(0, 0, 1280, 800)), usableRegions(1280, 800,
            listOf(hinge(620, 0, 660, 800, flat = true, separating = false))))
    }

    @Test
    fun hingeThatNeitherSeparatesNorOccludesPartitionsNothing() {
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(620, 0, 660, 800, separating = false, occluding = false))),
        )
    }

    @Test
    fun separatingNonOccludingFoldStillSplitsTheWindow() {
        assertEquals(
            listOf(RegionBounds(0, 0, 640, 800), RegionBounds(640, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(640, 0, 640, 800, occluding = false))),
        )
    }

    @Test
    fun occludingNonSeparatingCreaseLeavesTheWindowWhole() {
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(0, 300, 1280, 340, vertical = false, separating = false))),
        )
    }

    @Test
    fun verticalSeparatingHingeSplitsLeftAndRightEvenWhenFlat() {
        assertEquals(
            listOf(RegionBounds(0, 0, 600, 800), RegionBounds(640, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(600, 0, 640, 800, flat = true))),
        )
    }

    @Test
    fun horizontalSeparatingOccludingHingeSplitsTopAndBottom() {
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 300), RegionBounds(0, 340, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(0, 300, 1280, 340, vertical = false))),
        )
    }

    @Test
    fun zeroWidthSeparatingHingeSplitsAtItsLine() {
        assertEquals(
            listOf(RegionBounds(0, 0, 640, 800), RegionBounds(640, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(640, 0, 640, 800))),
        )
    }

    @Test
    fun zeroWidthHingeAtTheWindowEdgePartitionsNothing() {
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(0, 0, 0, 800))),
        )
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(1280, 0, 1280, 800))),
        )
    }

    @Test
    fun hingeOutsideTheWindowPartitionsNothing() {
        assertEquals(
            listOf(RegionBounds(0, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(2000, 0, 2100, 800))),
        )
    }

    @Test
    fun hingeAtTheWindowEdgeLeavesOneRegion() {
        assertEquals(
            listOf(RegionBounds(80, 0, 1280, 800)),
            usableRegions(1280, 800, listOf(hinge(0, 0, 80, 800))),
        )
    }

    @Test
    fun twoHingesLeaveThreeRegions() {
        assertEquals(
            listOf(
                RegionBounds(0, 0, 400, 800),
                RegionBounds(440, 0, 840, 800),
                RegionBounds(880, 0, 1280, 800),
            ),
            usableRegions(1280, 800, listOf(hinge(400, 0, 440, 800), hinge(840, 0, 880, 800))),
        )
    }

    @Test
    fun hingeCoveringTheWholeWindowLeavesNoRegion() {
        assertTrue(usableRegions(1280, 800, listOf(hinge(0, 0, 1280, 800))).isEmpty())
    }

    @Test
    fun zeroSizedWindowHasNoRegion() {
        assertTrue(usableRegions(0, 800, emptyList()).isEmpty())
    }

    @Test
    fun selectKeepsLocalWhenNothingOverlaps() {
        val local = Rect(10f, 20f, 110f, 120f)
        assertEquals(local, selectRegion(local, emptyList()))
        assertEquals(Rect.Zero, selectRegion(Rect.Zero, listOf(RegionBounds(0, 0, 1280, 800))))
    }

    @Test
    fun selectReturnsTheIntersectionWithASingleRegion() {
        assertEquals(
            Rect(20f, 30f, 400f, 800f),
            selectRegion(Rect(0f, 30f, 1280f, 800f), listOf(RegionBounds(20, 0, 400, 800))),
        )
    }

    @Test
    fun equalOverlapPrefersTheLeadingRegion() {
        val local = Rect(0f, 0f, 1200f, 800f)
        val regions = listOf(RegionBounds(0, 0, 600, 800), RegionBounds(600, 0, 1200, 800))
        assertEquals(Rect(0f, 0f, 600f, 800f), selectRegion(local, regions))
        assertEquals(Rect(600f, 0f, 1200f, 800f), selectRegion(local, regions, LayoutDirection.Rtl))
    }

    @Test
    fun aPaneAlreadyInOneHalfStaysInThatHalf() {
        val regions = listOf(RegionBounds(0, 0, 540, 800), RegionBounds(540, 0, 1080, 800))
        assertEquals(Rect(560f, 0f, 1080f, 800f), selectRegion(Rect(560f, 0f, 1080f, 800f), regions))
    }

    @Test
    fun equalAreaPrefersTheHigherRegion() {
        val local = Rect(0f, 100f, 1280f, 700f) // same overlap in top and bottom halves
        val regions = listOf(RegionBounds(0, 0, 1280, 300), RegionBounds(0, 500, 1280, 800))
        assertEquals(Rect(0f, 100f, 1280f, 300f), selectRegion(local, regions))
    }

    @Test
    fun theLargerOverlapWins() {
        val regions = listOf(RegionBounds(0, 0, 300, 800), RegionBounds(340, 0, 1280, 800))
        assertEquals(Rect(340f, 0f, 1280f, 800f), selectRegion(Rect(100f, 0f, 1280f, 800f), regions))
    }
}
