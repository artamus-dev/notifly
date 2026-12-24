package ph.notifly.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import ph.notifly.domain.model.Currencies
import ph.notifly.ui.theme.tabular

private fun decimalsOf(digits: Int) = if (digits == 0) "" else "(?:\\.[0-9]{1,$digits})?"

/** Parse minor units of [currency] without rounding or floating point; reject overflow and values finer than its minor unit. */
fun parseAmountMinor(text: String, currency: String = "PHP"): Long? {
    val digits = Currencies.digits(currency)
    val value = text.trim()
    if (!Regex("[0-9]+${decimalsOf(digits)}").matches(value)) return null
    val parts = value.split('.')
    val whole = parts[0].toLongOrNull() ?: return null
    val fraction = parts.getOrNull(1)?.padEnd(digits, '0')?.toLong() ?: 0L
    val factor = Currencies.factor(currency)
    if (whole > (Long.MAX_VALUE - fraction) / factor) return null
    return (whole * factor + fraction).takeIf { it > 0 }
}

fun amountText(minor: Long, currency: String = "PHP"): String {
    val digits = Currencies.digits(currency)
    val sign = if (minor < 0) "-" else ""
    val text = minor.toString().removePrefix("-")
    if (digits == 0) return sign + text
    val padded = text.padStart(digits + 1, '0')
    return sign + padded.dropLast(digits) + "." + padded.takeLast(digits)
}

/** A zero fee is valid only when entered explicitly. Blank, negative and sub-minor-unit inputs fail. */
internal fun parseFeeMinor(text: String, currency: String = "PHP"): Long? = parseAmountMinor(text, currency)
    ?: 0L.takeIf { Regex("0+" + decimalsOf(Currencies.digits(currency)).replace("[0-9]", "0")).matches(text.trim()) }

/** Thousands-grouped display only; never fed back into [parseAmountMinor]. A true minus leads: −₱1,529.00 or −USD 1,240.50. */
fun money(minor: Long, currency: String = "PHP"): String {
    val text = amountText(minor, currency)
    val negative = text.startsWith("-")
    val parts = text.removePrefix("-").split(".")
    val grouped = parts[0].reversed().chunked(3).joinToString(",").reversed()
    val symbol = if (currency == "PHP") "₱" else "$currency "
    return "${if (negative) "−" else ""}$symbol$grouped${parts.getOrNull(1)?.let { ".$it" } ?: ""}"
}

/** Keeps digits, one point with at most the currency's decimals, and a leading minus when [signed]; pasted commas drop. Null rejects the edit. */
internal fun amountInput(text: String, signed: Boolean, currency: String = "PHP"): String? {
    val clean = text.replace(",", "")
    val digits = Currencies.digits(currency)
    val decimals = if (digits == 0) "" else "(\\.[0-9]{0,$digits})?"
    return clean.takeIf { Regex((if (signed) "-?" else "") + "[0-9]*" + decimals).matches(it) }
}

/** Settles typed input once focus leaves: `1234.5` becomes `1234.50` for pesos. Input without digits stays as typed. */
internal fun padCents(text: String, currency: String = "PHP"): String {
    val digits = Currencies.digits(currency)
    val match = Regex("(-?)([0-9]*)(?:\\.([0-9]{0,$digits}))?").matchEntire(text) ?: return text
    val (sign, whole, cents) = match.destructured
    if (whole.isEmpty() && cents.isEmpty()) return text
    val head = "$sign${whole.trimStart('0').ifEmpty { "0" }}"
    return if (digits == 0) head else "$head.${cents.padEnd(digits, '0')}"
}

/** Draws commas into the whole part on screen only, so field values stay plain for [parseAmountMinor]. */
internal object GroupedAmount : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val sign = if (raw.startsWith("-")) 1 else 0
        val wholeEnd = raw.indexOf('.').takeIf { it >= 0 } ?: raw.length
        val out = StringBuilder()
        val toOut = IntArray(raw.length + 1)
        raw.forEachIndexed { i, c ->
            if (i > sign && i < wholeEnd && (wholeEnd - i) % 3 == 0) out.append(',')
            toOut[i] = out.length
            out.append(c)
        }
        toOut[raw.length] = out.length
        val toRaw = IntArray(out.length + 1)
        var o = 0
        for (t in 0..out.length) {
            while (o < raw.length && toOut[o] < t) o++
            toRaw[t] = o
        }
        return TransformedText(AnnotatedString(out.toString()), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = toOut[offset]
            override fun transformedToOriginal(offset: Int) = toRaw[offset]
        })
    }
}

/** The one money input: groups thousands as typed and pads cents on blur. [signed] admits a leading minus. */
@Composable
internal fun MoneyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    signed: Boolean = false,
    currency: String = "PHP",
    isError: Boolean = false,
    supportingText: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { amountInput(it, signed, currency)?.let(onValueChange) },
        modifier = modifier.onFocusChanged { if (!it.isFocused) padCents(value, currency).let { padded -> if (padded != value) onValueChange(padded) } },
        label = label, placeholder = placeholder, leadingIcon = { Text(if (currency == "PHP") "₱" else currency, style = LocalTextStyle.current.tabular()) }, supportingText = supportingText, isError = isError,
        visualTransformation = GroupedAmount, keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        textStyle = textStyle.tabular(), singleLine = true,
    )
}
