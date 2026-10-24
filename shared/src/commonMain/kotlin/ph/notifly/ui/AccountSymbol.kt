package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType

private val AccountType.symbol: DrawableResource get() = when (this) {
    AccountType.BANK -> Res.drawable.symbol_account_balance
    AccountType.CARD -> Res.drawable.symbol_credit_card
    AccountType.WALLET -> Res.drawable.symbol_account_balance_wallet
}

/** Cards show their network mark; banks and wallets use Material Symbols until a brand grants permission for its logo. */
@Composable
internal fun AccountSymbol(account: Account) {
    if (account.type == AccountType.CARD) return CardNetworkMark(account.cardType, size = 24.dp)
    Icon(painterResource(account.type.symbol), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Decorative leading tile: the first linked app's icon, else the account-type symbol in a rounded tile.
 * Cards use the plain card symbol because tiles that need the network mark already show it elsewhere.
 */
@Composable
internal fun AccountIcon(account: Account, modifier: Modifier = Modifier, size: Dp = 28.dp) =
    AppIcon(account.linkedApps.minOrNull(), account.name, modifier.clearAndSetSemantics {}, size) {
        Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = modifier.size(size).clearAndSetSemantics {}) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(painterResource(account.type.symbol), null, Modifier.size(size * 0.6f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
