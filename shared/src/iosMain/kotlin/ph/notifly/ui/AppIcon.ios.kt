package ph.notifly.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

@Composable
actual fun AppIcon(packageName: String?, label: String, modifier: Modifier, size: Dp, fallback: (@Composable () -> Unit)?) {
    if (fallback != null) fallback() else LetterAvatar(label, modifier, size)
}
