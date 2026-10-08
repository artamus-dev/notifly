package ph.notifly.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Card networks offered in the account form; [label] is what `Account.cardType` stores. */
internal enum class CardNetwork(val label: String, val logo: DrawableResource?) {
    VISA("Visa", Res.drawable.card_visa),
    MASTERCARD("Mastercard", Res.drawable.card_mastercard),
    JCB("JCB", Res.drawable.card_jcb),
    AMEX("American Express", Res.drawable.card_amex),
    UNIONPAY("UnionPay", null),
    DINERS("Diners Club", Res.drawable.card_diners),
    DISCOVER("Discover", Res.drawable.card_discover);

    companion object {
        /** Matches a stored card type, ignoring case; free text saved before the picker existed returns null. */
        fun of(cardType: String?): CardNetwork? = cardType?.trim()?.let { text ->
            entries.firstOrNull { it.label.equals(text, true) || it.name.equals(text, true) }
        }
    }
}

/**
 * Monochrome network mark for a card, tinted from the theme; networks without a bundled mark use the card
 * symbol. Decorative unless [describe]: rows that show it beside the card name already say what it is.
 */
@Composable
internal fun CardNetworkMark(cardType: String?, modifier: Modifier = Modifier, size: Dp = 28.dp, describe: Boolean = false) {
    val network = CardNetwork.of(cardType)
    Icon(painterResource(network?.logo ?: Res.drawable.symbol_credit_card),
        contentDescription = if (describe) network?.label ?: cardType?.takeIf { it.isNotBlank() } ?: "Card" else null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.size(size))
}
