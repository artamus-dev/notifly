package ph.notifly.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import ph.notifly.ui.theme.Space

/** Replaces a screen that has nothing to show because reading it failed; an empty ledger never lands here. */
@Composable
internal fun ReadErrorState(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    EmptyState("Couldn't load this", "Notifly couldn't read your data from this device just now. Try again.", modifier) {
        FilledTonalButton(onClick = onRetry) { Text("Try again") }
    }
}

/** Sits above data that is already on screen when a later read fails, so the figures aren't mistaken for current. */
@Composable
internal fun ReadErrorBanner(visible: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    if (!visible) return
    Surface(modifier.fillMaxWidth().padding(vertical = Space.sm).semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
        Row(Modifier.padding(start = Space.lg, end = Space.sm), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Couldn't refresh. What you see may be out of date.", Modifier.weight(1f).padding(vertical = Space.md),
                style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onRetry) { Text("Try again", color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

/** One read presentation for screens and forms: initial failure replaces content; later failures retain it. */
@Composable
internal fun ReadContent(model: ScreenModel, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val read by model.readState.collectAsState()
    Column(modifier) {
        if (read.failed && !read.loaded) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else {
            ReadErrorBanner(read.failed, model::retryRead)
            Box(Modifier.weight(1f)) { content() }
        }
    }
}
