package ph.notifly.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale

/** Longest side of a stored goal photo; anything larger is downscaled before it is kept. */
internal const val GOAL_PHOTO_MAX_SIDE = 720

/** [width] x [height] fitted inside a [maxSide] square, keeping the aspect ratio. */
internal fun scaledSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= maxSide) return width to height
    return (width.toLong() * maxSide / longest).toInt().coerceAtLeast(1) to (height.toLong() * maxSide / longest).toInt().coerceAtLeast(1)
}

/**
 * Opens the system photo picker. [onPicked] receives an upright, downscaled JPEG, or null when the
 * chosen file can't be used. Cancelling calls nothing.
 */
@Composable
expect fun rememberPhotoPicker(onPicked: (ByteArray?) -> Unit): () -> Unit

/** Decodes a stored goal photo for display; null when there is no photo or it can't be shown. */
@Composable
expect fun rememberGoalPhoto(bytes: ByteArray?): ImageBitmap?

@Composable
internal fun GoalPhotoBanner(photo: ImageBitmap, goalName: String, modifier: Modifier = Modifier) {
    Image(photo, contentDescription = goalName, contentScale = ContentScale.Crop,
        modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large))
}
