package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.EaseOutExpo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.roundToLong
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.voice
import ph.notifly.ui.theme.Space

/** The n whose last stroke is a tick. */
@Composable
fun NotiflyMark(modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.primary) {
    Icon(painterResource(Res.drawable.notifly_mark), contentDescription = null, modifier = modifier.size(size), tint = tint)
}

/** The app's own avatar, for rows no other app produced. */
@Composable
internal fun NotiflyAvatar(size: Dp = 40.dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        NotiflyMark(size = size * 0.6f, tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
internal fun Wordmark(suffix: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        NotiflyMark(size = 26.dp)
        Text("notifly", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.045).em))
        suffix?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Pending is an open ring; confirming closes it into a filled tick. Decorative: rows announce status in words. */
@Composable
internal fun StatusMark(confirmed: Boolean, size: Dp = 22.dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (confirmed) Box(Modifier.fillMaxSize().background(MaterialTheme.accents.confirmed, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(Res.drawable.symbol_check), null, Modifier.size(size * 0.68f), tint = MaterialTheme.accents.onConfirmed)
        }
        else Box(Modifier.size(size * 0.64f).border(2.dp, MaterialTheme.colorScheme.tertiary, CircleShape))
    }
}

@Composable
internal fun SectionHeader(title: String, modifier: Modifier = Modifier, topPadding: Dp = 24.dp, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, top = topPadding).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
internal fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.md, Alignment.CenterVertically)) {
        NotiflyMark(size = 40.dp, tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.voice, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/** Mono stamp under the mark, as on the brand sheet. */
@Composable
internal fun BrandFooter(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = Space.xxl), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        NotiflyMark(size = 28.dp)
        Text("READ ON-DEVICE · COUNTED BY YOU", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun brandCardColors() = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)

/** Amount with the centavos dimmed, as the brand sets money. */
internal fun splitMoney(minor: Long, cents: Color) = splitMoney(money(minor), cents)

/** Dims everything from the last '.' of already formatted [text]. */
internal fun splitMoney(text: String, cents: Color) = buildAnnotatedString {
    val dot = text.lastIndexOf('.')
    append(text.substring(0, dot))
    withStyle(SpanStyle(color = cents)) { append(text.substring(dot)) }
}

/** M3 emphasized-decelerate: fast start that settles gently. */
internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** Keys already counted up since process start, so each balance rolls once per app launch. */
private val countedUp = mutableSetOf<String>()

private class CountUp(var from: Long, var to: Long, var revealed: Boolean)

/**
 * The figure [target] (centavos) to show for [key]. Plays a one-time climb from zero when [ready] first turns true,
 * unless [hidden] then or the key already played this launch; unhiding later does not play it. Later changes of [target]
 * tween from the figure on screen. The first climb waits at zero while [LocalEntranceHeld] covers the screen.
 */
@Composable
internal fun rememberCountUp(target: Long, key: String, ready: Boolean, hidden: Boolean): () -> Long {
    val play = remember(key, ready) { ready && countedUp.add(key) && !hidden }
    val state = remember(key, play) { CountUp(if (play) 0L else target, target, !play) }
    val fraction = remember(key, play) { Animatable(if (play) 0f else 1f) }
    val held = LocalEntranceHeld.current
    LaunchedEffect(target, held, hidden) {
        if (hidden) {
            state.from = target; state.to = target; state.revealed = true
            fraction.snapTo(1f)
            return@LaunchedEffect
        }
        if (!state.revealed) {
            state.to = target
            if (held) return@LaunchedEffect
            state.revealed = true
            fraction.animateTo(1f, tween(900, easing = EaseOutExpo))
        } else if (state.to != target) {
            state.from = state.from + ((state.to - state.from) * fraction.value).roundToLong()
            state.to = target
            fraction.snapTo(0f)
            fraction.animateTo(1f, tween(450, easing = EaseOutCubic))
        } else if (fraction.value < 1f) {
            fraction.animateTo(1f, tween(450, easing = EaseOutCubic))
        }
    }
    return { state.from + ((state.to - state.from) * fraction.value).roundToLong() }
}

/**
 * [minor] in centavos as money that counts up once per [key] per launch when [ready] and tweens on later changes.
 * [hidden] obscures the figure; an entrance first made ready while hidden is skipped (see [rememberCountUp]).
 * TalkBack reads the final figure with [prefix], or "Amount hidden" while hidden.
 * [minLines] reserves vertical space even when the amount fits on fewer lines.
 */
@Composable
internal fun CountUpMoney(
    minor: Long, key: String, ready: Boolean, hidden: Boolean, cents: Color, style: TextStyle, modifier: Modifier = Modifier,
    prefix: String = "", color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE, autoSize: TextAutoSize? = null, minLines: Int = 1,
    shown: () -> Long = rememberCountUp(minor, key, ready, hidden),
) {
    Text(AnnotatedString(prefix) + splitMoney(shown(), cents), color = color, style = style.tabular(),
        maxLines = maxLines, minLines = minLines, autoSize = autoSize,
        modifier = modifier.then(hiddenMoneyModifier(hidden)).semantics { contentDescription = if (hidden) "Amount hidden" else prefix + money(minor) })
}

/** Sign in front of the currency, with a true minus: −₱1,529.00. */
internal fun signedMoney(minor: Long) = (if (minor > 0) "+" else "") + money(minor)
