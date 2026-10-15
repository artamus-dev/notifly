package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle

/**
 * Counts between exact centavo values with a value tween; Compose honors the system animator duration scale.
 * [key] identifies the once-per-launch count-up entrance, enabled by [ready]; see [rememberCountUp].
 * Screen readers receive the target amount, or "Amount hidden" when [hidden] obscures the figure.
 */
@Composable
internal fun AnimatedMoney(amount: Long, hidden: Boolean, key: String, ready: Boolean, style: TextStyle,
                           modifier: Modifier = Modifier, autoSize: TextAutoSize? = null, minLines: Int = 1, maxLines: Int = 1) {
    // The wrapper clears and replaces the semantics so the figure is announced once, as the target amount or "Amount hidden".
    Box(modifier.clearAndSetSemantics { contentDescription = if (hidden) "Amount hidden" else money(amount) }) {
        CountUpMoney(amount, key, ready, hidden, LocalContentColor.current.copy(alpha = 0.55f), style = style,
            minLines = minLines, maxLines = maxLines, autoSize = autoSize)
    }
}
