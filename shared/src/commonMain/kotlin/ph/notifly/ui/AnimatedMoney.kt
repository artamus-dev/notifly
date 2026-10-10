package ph.notifly.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle

/**
 * Animates changes between exact centavo values; Compose honors the system animator duration scale.
 * [key] identifies the once-per-launch count-up entrance, enabled by [ready]; see [rememberCountUp].
 * Screen readers receive the target amount, or "Amount hidden" when [hidden] obscures the figure.
 */
@Composable
internal fun AnimatedMoney(amount: Long, hidden: Boolean, key: String, ready: Boolean, style: TextStyle,
                           modifier: Modifier = Modifier, autoSize: TextAutoSize? = null, minLines: Int = 1, maxLines: Int = 1) {
    // Outside AnimatedContent: the first real amount arrives with ready, and the outgoing placeholder slot must not claim the entrance.
    val progress = rememberCountUp(key, ready, hidden)
    AnimatedContent(targetState = amount, modifier = modifier.clearAndSetSemantics {
        contentDescription = if (hidden) "Amount hidden" else money(amount)
    }, transitionSpec = {
        (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 }) togetherWith
            (fadeOut(tween(120)) + slideOutVertically(tween(220)) { -it / 4 })
    }, label = "Balance") { value ->
        CountUpMoney(value, key, ready, hidden, LocalContentColor.current.copy(alpha = 0.55f),
            style = style, minLines = minLines, maxLines = maxLines, autoSize = autoSize, progress = progress)
    }
}
