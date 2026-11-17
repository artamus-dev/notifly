package ph.notifly.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_close
import org.jetbrains.compose.resources.painterResource
import kotlin.math.max

@Composable
internal fun LoanImageDialog(image: ImageBitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = edgeToEdgeDialogProperties()) {
        // A dialog is its own window, so it needs the app's screen-capture policy too.
        ProtectSensitiveWindow()
        EdgeToEdgeDialogBars()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
                Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTooltip("Close") { IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.symbol_close), "Close") } }
                    Text("Loan image", style = MaterialTheme.typography.titleLarge)
                }
                ZoomableImage(image, Modifier.weight(1f).fillMaxWidth())
                Text("Pinch or double-tap to zoom. Drag to move.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun ZoomableImage(image: ImageBitmap, modifier: Modifier) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    fun clamp(o: androidx.compose.ui.geometry.Offset, s: Float): androidx.compose.ui.geometry.Offset {
        // Reads the viewport state on each call: the gesture lambdas outlive the first composition.
        val fittedW = viewport.width.toFloat()
        val fittedH = fittedW * image.height / image.width
        val maxX = max(0f, (fittedW * s - viewport.width) / 2)
        val maxY = max(0f, (fittedH * s - viewport.height) / 2)
        return androidx.compose.ui.geometry.Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    // A statement reads from the top, so 1x starts at its first line rather than its middle.
    fun reset() { scale = 1f; offset = clamp(androidx.compose.ui.geometry.Offset(0f, Float.MAX_VALUE), 1f) }
    LaunchedEffect(viewport) { if (scale == 1f) reset() }
    fun zoomTo(s: Float) {
        scale = s.coerceIn(1f, 5f)
        offset = clamp(offset, scale)
    }
    val density = LocalDensity.current
    Box(modifier.clipToBounds().onSizeChanged { viewport = it }
        .pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 5f)
                offset = clamp(offset + pan, scale)
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(onDoubleTap = {
                if (scale > 1f) reset() else zoomTo(2.5f)
            })
        }
        .semantics {
            customActions = listOf(
                CustomAccessibilityAction("Zoom in") { zoomTo(scale * 1.5f); true },
                CustomAccessibilityAction("Zoom out") { zoomTo(scale / 1.5f); true },
                CustomAccessibilityAction("Reset zoom") { reset(); true })
        }, contentAlignment = Alignment.Center) {
        // Required size lets a tall screenshot overflow the viewport so it can be dragged at 1x.
        if (viewport.width > 0) Image(image, "Shared loan image", Modifier
            .requiredSize(with(density) { viewport.width.toDp() }, with(density) { (viewport.width.toFloat() * image.height / image.width).toDp() })
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
    }
}
