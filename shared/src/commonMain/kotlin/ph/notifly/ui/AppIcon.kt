package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_account_balance_wallet
import org.jetbrains.compose.resources.painterResource

/**
 * Launcher icon for [packageName], or [fallback] (a letter avatar by default) when there is no installed app to show.
 * The icon keeps the shape the launcher gave it and the avatar uses small rounded corners, matching the Home account cards.
 */
@Composable
expect fun AppIcon(packageName: String?, label: String, modifier: Modifier = Modifier, size: Dp = 40.dp,
                   fallback: (@Composable () -> Unit)? = null)

/** Decorative: the row beside it names the account, so TalkBack never reads the initial. */
@Composable
internal fun LetterAvatar(label: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = modifier.size(size).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val initial = label.firstOrNull { it.isLetterOrDigit() }
            if (initial != null) Text(initial.uppercase(), style = if (size < 32.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium)
            else Icon(painterResource(Res.drawable.symbol_account_balance_wallet), null, Modifier.size(size * 0.55f))
        }
    }
}

/** Captures store the app label, transactions the package; this resolves either to a package. */
internal fun Map<String, String>.packageFor(labelOrPackage: String?): String? =
    labelOrPackage?.takeIf { it in this } ?: entries.firstOrNull { it.value == labelOrPackage }?.key

/** Like [packageFor], but null when several apps share the label: a capture stores only the label, so the sender is unknown. */
internal fun Map<String, String>.uniquePackageFor(labelOrPackage: String?): String? =
    labelOrPackage?.takeIf { it in this } ?: entries.filter { it.value == labelOrPackage }.singleOrNull()?.key
