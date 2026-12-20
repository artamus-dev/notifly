package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle

/** Exact money with a brief update acknowledgement; screen readers receive the same target value. */
@Composable
internal fun AnimatedMoney(amount: Long, hidden: Boolean, key: String, ready: Boolean, style: TextStyle,
                           modifier: Modifier = Modifier, autoSize: TextAutoSize? = null, minLines: Int = 1, maxLines: Int = 1,
                           currency: String = "PHP") {
    // The wrapper clears and replaces the semantics so the figure is announced once, as the target amount or "Amount hidden".
    Box(modifier.clearAndSetSemantics { contentDescription = if (hidden) "Amount hidden" else money(amount, currency) }) {
        CountUpMoney(amount, key, ready, hidden, LocalContentColor.current, style = style,
            minLines = minLines, maxLines = maxLines, autoSize = autoSize, currency = currency)
    }
}
