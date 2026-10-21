package ph.notifly.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

@Composable
actual fun rememberPhotoPicker(onPicked: (ByteArray?) -> Unit): () -> Unit = { onPicked(null) }

@Composable
actual fun rememberGoalPhoto(bytes: ByteArray?): ImageBitmap? = null
