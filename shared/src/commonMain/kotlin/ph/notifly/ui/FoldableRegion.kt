package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.LayoutDirection

/** One hinge-free rectangle in window pixels. */
internal data class RegionBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height
    fun toRect(): Rect = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

/**
 * The integer pixels a crease spanning the continuous range [from, to) touches. A rect's end edge
 * is exclusive, so [to) covers up to `ceil(to) - 1`; a partially covered pixel still counts. A
 * zero-width range [p, p) covers no pixel but still reads as a split at p in [freeSegments].
 */
private fun coverBand(from: Float, to: Float): IntRange = from.toInt()..(kotlin.math.ceil(to).toInt() - 1)

private fun freeSegments(total: Int, bands: List<IntRange>): List<IntRange> {
    if (total <= 0) return emptyList()
    val segments = mutableListOf<IntRange>()
    var cursor = 0
    for (band in bands.filter { it.last >= 0 && it.first < total }.sortedBy { it.first }) {
        val freeEnd = band.first.coerceAtLeast(cursor)
        if (freeEnd > cursor) segments += cursor..(freeEnd - 1)
        cursor = (band.last + 1).coerceIn(cursor, total)
    }
    if (cursor < total) segments += cursor..(total - 1)
    return segments
}

/**
 * Rectangles of a [width]x[height] window (px) not crossed by a separating fold or hinge.
 * Non-separating creases leave the space whole; a zero-width separating fold splits at its line.
 */
internal fun usableRegions(width: Int, height: Int, hinges: List<HingeInfo>): List<RegionBounds> {
    val active = hinges.filter { it.isSeparating }
    val xBands = active.filter { it.isVertical }.map { coverBand(it.bounds.left, it.bounds.right) }
    val yBands = active.filter { !it.isVertical }.map { coverBand(it.bounds.top, it.bounds.bottom) }
    val xSegments = freeSegments(width, xBands)
    val ySegments = freeSegments(height, yBands)
    return xSegments.flatMap { x -> ySegments.map { y -> RegionBounds(x.first, y.first, x.last + 1, y.last + 1) } }
}

/**
 * The region of [regions] (window px) that best fits [local] (window px): the largest overlap wins,
 * so a pane already sitting in one half keeps its own half instead of jumping across the hinge.
 * Ties go to the region higher on screen, then closer to the leading edge. With no overlapping
 * region (no hinge) [local] itself is returned.
 */
internal fun selectRegion(
    local: Rect,
    regions: List<RegionBounds>,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Rect {
    val candidates = regions.map { it.toRect().intersect(local) }.filter { it.width > 0f && it.height > 0f }
    return candidates.maxWithOrNull(compareBy(
        { (it.width.toDouble() * it.height.toDouble()) },
        { -it.top },
        { if (layoutDirection == LayoutDirection.Ltr) -it.left else it.right },
    )) ?: local
}

/** How far (px) a sheet centred in a [windowWidth]-px window must move to centre on [region] instead. */
internal fun sheetShift(windowWidth: Int, region: Rect): Float = region.center.x - windowWidth / 2f

/**
 * The hinge-free region (window px) that holds [bounds], or null when no separating crease splits the window.
 * Modal sheets centre on the whole window from their own dialog, so a screen measures itself and asks here.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun foldRegionOf(bounds: Rect): Rect? {
    val posture = currentWindowAdaptiveInfo().windowPosture
    val window = LocalWindowInfo.current.containerSize
    val regions = remember(window, posture) { usableRegions(window.width, window.height, posture.hingeList) }
    val layoutDirection = LocalLayoutDirection.current
    return if (regions.size < 2 || bounds.isEmpty) null else selectRegion(bounds, regions, layoutDirection)
}

/**
 * Keeps [content] inside a single hinge-free region of the window. Without an active crease the
 * content fills [modifier] unchanged; with one, the largest region overlapping the content's space
 * is used, so a task never straddles the fold. Tabletop keeps the active task in the top region.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun FoldableRegion(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val posture = currentWindowAdaptiveInfo().windowPosture
    val window = LocalWindowInfo.current.containerSize
    val regions = remember(window, posture) { usableRegions(window.width, window.height, posture.hingeList) }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var space by remember { mutableStateOf(Rect.Zero) }
    val target = remember(regions, space, layoutDirection) { selectRegion(space, regions, layoutDirection) }
    Box(modifier, contentAlignment = AbsoluteAlignment.TopLeft) {
        Box(Modifier.matchParentSize().onGloballyPositioned { space = it.boundsInWindow() })
        if (target.width > 0f && target.height > 0f) {
            with(density) {
                Box(
                    Modifier
                        .absoluteOffset(x = (target.left - space.left).toDp(), y = (target.top - space.top).toDp())
                        .width(target.width.toDp())
                        .height(target.height.toDp()),
                    contentAlignment = contentAlignment,
                ) { content() }
            }
        }
    }
}
