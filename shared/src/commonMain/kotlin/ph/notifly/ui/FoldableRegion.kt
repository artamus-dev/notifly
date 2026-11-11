package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.unit.dp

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

/**
 * Window bounds (px) of the hinge-free screen or pane being composed; empty outside one. Sheets and full-window
 * dialogs open in their own windows, so they read this to stay on their caller's side of a hinge.
 */
internal val LocalFoldAnchor = compositionLocalOf { Rect.Zero }

/** The whole hinge-free region holding most of [anchor]; null when no separating crease splits the window. */
internal fun anchorRegion(
    anchor: Rect,
    regions: List<RegionBounds>,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Rect? {
    if (regions.size < 2 || anchor.isEmpty) return null
    val part = selectRegion(anchor, regions, layoutDirection)
    return regions.map { it.toRect() }.firstOrNull { it.contains(part.center) }
}

/** How far (px) a sheet centered in a [windowWidth]-px window must move to center on [region] instead. */
internal fun sheetShift(windowWidth: Int, region: Rect): Float = region.center.x - windowWidth / 2f

/**
 * [ModalBottomSheet] that stays in one half of a split foldable: the half holding [LocalFoldAnchor], or with no
 * anchor the top, then leading, half; under a horizontal hinge it stays below the hinge. Without a separating crease
 * it is the stock sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun FoldAwareBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val posture = currentWindowAdaptiveInfo().windowPosture
    val window = LocalWindowInfo.current.containerSize
    val regions = remember(window, posture) { usableRegions(window.width, window.height, posture.hingeList) }
    val anchor = LocalFoldAnchor.current.takeUnless { it.isEmpty } ?: Rect(0f, 0f, window.width.toFloat(), window.height.toFloat())
    val half = anchorRegion(anchor, regions, LocalLayoutDirection.current)
    // A sheet rises from the bottom edge, so under a horizontal hinge (tabletop) it stays in the lowest region.
    // The modifier sizes the sheet's whole window-filling container, so it is moved down as well as capped.
    val floorTop = regions.maxOfOrNull { it.top } ?: 0
    val density = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = with(density) {
            Modifier.absoluteOffset(x = half?.let { sheetShift(window.width, it).toDp() } ?: 0.dp, y = floorTop.toDp())
                .then(if (floorTop > 0) Modifier.heightIn(max = (window.height - floorTop).toDp()) else Modifier)
        },
        sheetState = sheetState,
        sheetMaxWidth = if (half == null) BottomSheetDefaults.SheetMaxWidth else with(density) { minOf(half.width.toDp(), BottomSheetDefaults.SheetMaxWidth) },
        content = content,
    )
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
    // A full-window dialog (the PIN keypad) follows the screen that opened it rather than defaulting to the leading half.
    val anchor = LocalFoldAnchor.current
    val target = remember(regions, space, anchor, layoutDirection) {
        anchorRegion(anchor, regions, layoutDirection)?.intersect(space)?.takeIf { it.width > 0f && it.height > 0f }
            ?: selectRegion(space, regions, layoutDirection)
    }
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
                ) { CompositionLocalProvider(LocalFoldAnchor provides target) { content() } }
            }
        }
    }
}
