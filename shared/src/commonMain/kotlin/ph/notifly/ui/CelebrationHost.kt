package ph.notifly.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val BIG_PARTICLES = 40
private const val SMALL_PARTICLES = 12
private const val BIG_MS = 1300
private const val SMALL_MS = 700
private const val FADE_FROM = 0.65f
private const val GRAVITY = 0.9f

private val SAME_MOMENT = 1.seconds

/** A confirm that also sets off a celebration vibrates once, whichever of the two reaches the screen first. */
internal class ConfirmBuzz(private val time: TimeSource = TimeSource.Monotonic) {
    private var last: Pair<Boolean, TimeMark>? = null

    fun play(celebration: Boolean, vibrate: () -> Unit) {
        val previous = last
        if (previous != null && previous.first != celebration && previous.second.elapsedNow() < SAME_MOMENT) {
            last = null
            return
        }
        last = celebration to time.markNow()
        vibrate()
    }
}

private class Particle(val vx: Float, val vy: Float, val size: Dp, val spin: Float, val rounded: Boolean, val color: Color)

private fun confetti(seed: Int, small: Boolean, palette: List<Color>): List<Particle> {
    val random = Random(seed = seed)
    return List(if (small) SMALL_PARTICLES else BIG_PARTICLES) { i ->
        val angle = if (small) random.nextDouble(0.0, 2 * PI) else random.nextDouble(-150.0, -30.0) * PI / 180
        val speed = if (small) random.nextDouble(0.3, 0.7) else random.nextDouble(0.7, 1.2)
        Particle(
            vx = (cos(angle) * speed).toFloat(),
            vy = (sin(angle) * speed).toFloat(),
            size = (if (small) random.nextDouble(4.0, 7.0) else random.nextDouble(6.0, 12.0)).toFloat().dp,
            spin = random.nextDouble(-540.0, 540.0).toFloat(),
            rounded = random.nextBoolean(),
            color = palette[i % palette.size],
        )
    }
}

@Composable
internal fun ConfettiBurst(playKey: Any?, animated: Boolean, modifier: Modifier = Modifier, small: Boolean = false) {
    val palette = MaterialTheme.accents.chart + listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
    val particles = remember(playKey, small, palette) { confetti(playKey.hashCode(), small, palette) }
    val progress = remember(playKey) { Animatable(0f) }
    LaunchedEffect(playKey) {
        if (playKey != null && animated) progress.animateTo(1f, tween(if (small) SMALL_MS else BIG_MS, easing = LinearEasing))
    }
    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        if (animated && playKey != null) {
            val p = progress.value
            val seconds = p * (if (small) SMALL_MS else BIG_MS) / 1000f
            val alpha = if (p < FADE_FROM) 1f else (1f - p) / (1f - FADE_FROM)
            val unit = size.minDimension
            val origin = if (small) Offset(size.width / 2, size.height / 2) else Offset(size.width / 2, size.height * 0.62f)
            particles.forEach { q ->
                val x = origin.x + q.vx * unit * seconds
                val y = origin.y + q.vy * unit * seconds + 0.5f * GRAVITY * unit * seconds * seconds
                val s = q.size.toPx()
                rotate(q.spin * seconds, pivot = Offset(x, y)) {
                    if (q.rounded) drawRoundRect(q.color.copy(alpha = alpha), topLeft = Offset(x - s / 2, y - s / 4), size = Size(s, s / 2), cornerRadius = CornerRadius(s / 6))
                    else drawCircle(q.color.copy(alpha = alpha), radius = s / 2, center = Offset(x, y))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CelebrationHost(
    celebration: Celebration?, animated: Boolean, hidden: Boolean,
    onDismiss: () -> Unit, onOpen: (String) -> Unit, showSnackbar: suspend (String) -> Unit, vibrate: () -> Unit,
) {
    if (celebration == null) return
    if (celebration.size == CelebrationSize.BIG) {
        LaunchedEffect(celebration.key) { vibrate() }
        val iconScale = remember(celebration.key) { Animatable(if (animated) 0.6f else 1f) }
        LaunchedEffect(celebration.key) {
            if (animated) iconScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
        }
        FoldAwareBottomSheet(onDismissRequest = onDismiss) {
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    Icon(painterResource(Res.drawable.symbol_celebration), contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(56.dp).graphicsLayer { scaleX = iconScale.value; scaleY = iconScale.value })
                    Text(celebration.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() })
                    Text(celebration.detail, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    celebration.amountMinor?.let {
                        AnimatedMoney(amount = it, hidden = hidden, key = celebration.key, ready = animated, style = MaterialTheme.typography.titleLarge)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        celebration.route?.let { route -> TextButton(onClick = { onOpen(route); onDismiss() }) { Text("View") } }
                        Button(onClick = onDismiss) { Text("Nice") }
                    }
                }
                ConfettiBurst(celebration.key, animated, Modifier.matchParentSize())
            }
        }
    } else {
        LaunchedEffect(celebration.key) {
            vibrate()
            showSnackbar(celebration.title + ". " + celebration.detail)
            onDismiss()
        }
        Box(Modifier.fillMaxSize()) { ConfettiBurst(celebration.key, animated, small = true) }
    }
}
