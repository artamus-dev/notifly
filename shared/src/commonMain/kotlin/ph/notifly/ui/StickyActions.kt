package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay

internal val LocalAppSnackbar = staticCompositionLocalOf<SnackbarHostState?> { null }

@Composable
internal fun AppSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val data = state.currentSnackbarData
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(data, accessibility) {
        if (data != null) {
            val base = when (data.visuals.duration) {
                SnackbarDuration.Short -> 2_000L
                SnackbarDuration.Long -> 4_000L
                SnackbarDuration.Indefinite -> return@LaunchedEffect
            }
            val timeout = accessibility?.calculateRecommendedTimeoutMillis(base, false, true, data.visuals.actionLabel != null) ?: base
            delay(timeout)
            data.dismiss()
        }
    }
    Box(modifier.padding(bottom = LocalBottomNavigationClearance.current).semantics(mergeDescendants = true) {
        if (data != null) {
            liveRegion = LiveRegionMode.Polite
            dismiss { data.dismiss(); true }
        }
    }, contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
        data?.let { Snackbar(it) }
    }
}

internal class DestinationActionSlot {
    var action by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
    /** Replaces the destination's whole top bar while rows are selected. */
    var selectionBar by mutableStateOf<(@Composable () -> Unit)?>(null)
}

internal val LocalDestinationActionSlot = staticCompositionLocalOf<DestinationActionSlot?> { null }

@Composable
internal fun StickyActionSurface(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/**
 * A measured destination under 400dp tall can't fit a sticky bar, so its action moves to the top bar.
 * Unmeasured is [Dp.Unspecified]; a measured 0dp (a keyboard filling a short window) still moves it.
 */
internal fun stickyActionToTopBar(hasTopBarAction: Boolean, availableHeight: Dp): Boolean =
    hasTopBarAction && availableHeight.isSpecified && availableHeight < 400.dp

/** The owning destination already consumes system bars; this scaffold consumes the remaining IME inset. */
@Composable
internal fun StickyActionScaffold(
    actions: @Composable ColumnScope.() -> Unit,
    topBarAction: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    val snackbar = LocalAppSnackbar.current ?: remember { SnackbarHostState() }
    val slot = LocalDestinationActionSlot.current
    val density = LocalDensity.current
    // This destination's own height (not the window's): a pane, a folded half or a short landscape
    // window can all be far shorter than the container. Measured inside imePadding, so it already
    // excludes the keyboard; the bottom bar's own height is not part of it, which is what we test.
    var availableHeight by remember { mutableStateOf(Dp.Unspecified) }
    val moveActionToTopBar = stickyActionToTopBar(slot != null && topBarAction != null, availableHeight)
    SideEffect { slot?.action = if (moveActionToTopBar) topBarAction else null }
    DisposableEffect(slot) { onDispose { slot?.action = null } }
    Scaffold(Modifier.fillMaxSize().imePadding().onSizeChanged { availableHeight = with(density) { it.height.toDp() } }, contentWindowInsets = WindowInsets(0),
        bottomBar = { if (!moveActionToTopBar) StickyActionSurface(actions) },
        snackbarHost = { AppSnackbarHost(snackbar, Modifier.padding(bottom = 8.dp)) }) { padding ->
        content(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding))
    }
}
