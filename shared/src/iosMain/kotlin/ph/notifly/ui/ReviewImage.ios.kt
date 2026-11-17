package ph.notifly.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.DialogProperties

actual fun reviewImageBitmap(handle: String): ImageBitmap? = null

actual fun releaseReviewImage(handle: String) = Unit

actual fun edgeToEdgeDialogProperties() = DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false)

@Composable
actual fun EdgeToEdgeDialogBars() = Unit
