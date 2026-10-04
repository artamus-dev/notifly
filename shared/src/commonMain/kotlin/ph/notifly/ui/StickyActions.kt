package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

internal val LocalAppSnackbar = staticCompositionLocalOf<SnackbarHostState?> { null }

internal class DestinationActionSlot {
    var action by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
}

internal val LocalDestinationActionSlot = staticCompositionLocalOf<DestinationActionSlot?> { null }

@Composable
internal fun StickyActionSurface(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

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
    val windowInfo = LocalWindowInfo.current
    val availableHeight = with(density) { (windowInfo.containerSize.height - WindowInsets.ime.getBottom(this)).toDp() }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val moveActionToTopBar = topBarAction != null && imeVisible && availableHeight < 400.dp
    SideEffect { slot?.action = if (moveActionToTopBar) topBarAction else null }
    DisposableEffect(slot) { onDispose { slot?.action = null } }
    Scaffold(Modifier.fillMaxSize().imePadding(), contentWindowInsets = WindowInsets(0),
        bottomBar = { if (!moveActionToTopBar) StickyActionSurface(actions) },
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 8.dp)) }) { padding ->
        content(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding))
    }
}
