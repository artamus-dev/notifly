package ph.notifly.ui

import androidx.compose.ui.text.AnnotatedString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoneyTest {
    @Test fun signedMoneyHandlesTheFullLongRange() {
        assertEquals("+₱1,234,567.89", signedMoney(123456789L))
        assertEquals("−₱1,234,567.89", signedMoney(-123456789L))
        assertEquals("₱0.00", signedMoney(0L))
        assertEquals("+₱92,233,720,368,547,758.07", signedMoney(Long.MAX_VALUE))
        assertEquals("−₱92,233,720,368,547,758.08", signedMoney(Long.MIN_VALUE))
    }

    @Test fun exactCentavosAndValidation() {
        assertEquals(12345L, parseAmountMinor("123.45"))
        assertEquals(10L, parseAmountMinor("0.1"))
        assertEquals(Long.MAX_VALUE, parseAmountMinor("92233720368547758.07"))
        listOf("", "0", "-1", "1.001", "NaN", "1e3", "92233720368547758.08").forEach { assertNull(parseAmountMinor(it)) }
        assertEquals("-92233720368547758.08", amountText(Long.MIN_VALUE))
    }
    @Test fun moneyGroupsThousandsAndAmountTextRoundTrips() {
        assertEquals("₱1,234,567.89", money(123456789L))
        assertEquals("−₱1,234,567.89", money(-123456789L))
        assertEquals("₱0.00", money(0L))
        listOf(5L, 12345L, 123456789L, Long.MAX_VALUE).forEach {
            assertEquals(it, parseAmountMinor(amountText(it)))
        }
    }

    @Test fun moneyFieldGroupsOnScreenAndKeepsValuePlain() {
        assertEquals("1234.5", amountInput("1,234.5", signed = false))
        assertNull(amountInput("1.234", signed = false))
        assertNull(amountInput("-5", signed = false))
        assertEquals("-5", amountInput("-5", signed = true))
        assertEquals("1234.50", padCents("1234.5"))
        assertEquals("0.50", padCents(".5"))
        assertEquals("7.00", padCents("007"))
        listOf("", "-", ".").forEach { assertEquals(it, padCents(it)) }

        val shown = GroupedAmount.filter(AnnotatedString("-1234567.8"))
        assertEquals("-1,234,567.8", shown.text.text)
        val map = shown.offsetMapping
        assertEquals(3, map.originalToTransformed(2))
        assertEquals(12, map.originalToTransformed(10))
        assertEquals(2, map.transformedToOriginal(3))
        (0..12).forEach { assertTrue(map.transformedToOriginal(it) in 0..10) }
    }

    @Test fun zeroDecimalCurrencyHasNoPoint() {
        assertEquals(30000L, parseAmountMinor("30000", "JPY"))
        listOf("1.5", "1.", "0", "").forEach { assertNull(parseAmountMinor(it, "JPY")) }
        assertEquals("30000", amountText(30000L, "JPY"))
        assertEquals("-5", amountText(-5L, "JPY"))
        assertEquals("JPY 30,000", money(30000L, "JPY"))
        assertEquals("−JPY 1,234,567", money(-1234567L, "JPY"))
        assertEquals("JPY 0", money(0L, "JPY"))
        assertEquals("12", amountInput("1,2", signed = false, currency = "JPY"))
        assertNull(amountInput("1.5", signed = false, currency = "JPY"))
        assertEquals("7", padCents("007", "JPY"))
        assertEquals(0L, parseFeeMinor("0", "JPY"))
        assertNull(parseFeeMinor("0.0", "JPY"))
        assertEquals(Long.MAX_VALUE, parseAmountMinor("9223372036854775807", "JPY"))
        assertNull(parseAmountMinor("9223372036854775808", "JPY"))
    }

    @Test fun threeDecimalCurrencyKeepsThreeDigits() {
        assertEquals(1250L, parseAmountMinor("1.25", "KWD"))
        assertEquals(1L, parseAmountMinor("0.001", "KWD"))
        assertNull(parseAmountMinor("1.2345", "KWD"))
        assertEquals("1.250", amountText(1250L, "KWD"))
        assertEquals("0.005", amountText(5L, "KWD"))
        assertEquals("KWD 1.250", money(1250L, "KWD"))
        assertEquals("−KWD 1,001.001", money(-1001001L, "KWD"))
        assertEquals("1.234", amountInput("1.234", signed = false, currency = "KWD"))
        assertNull(amountInput("1.2345", signed = false, currency = "KWD"))
        assertEquals("1.250", padCents("1.25", "KWD"))
        assertEquals("0.500", padCents(".5", "KWD"))
        assertEquals(0L, parseFeeMinor("0.000", "KWD"))
        assertEquals(Long.MAX_VALUE, parseAmountMinor("9223372036854775.807", "KWD"))
        assertNull(parseAmountMinor("9223372036854775.808", "KWD"))
        listOf(1L, 1250L, Long.MAX_VALUE).forEach { assertEquals(it, parseAmountMinor(amountText(it, "KWD"), "KWD")) }
    }

    @Test fun nonPesoTwoDecimalDisplayUsesIsoCode() {
        assertEquals("USD 1,240.50", money(124050L, "USD"))
        assertEquals("−USD 1,240.50", money(-124050L, "USD"))
        assertEquals("USD 0.00", money(0L, "USD"))
        assertEquals(124050L, parseAmountMinor("1240.5", "USD"))
    }

    @Test fun pesoOutputIsUnchangedByExplicitCurrency() {
        listOf(0L, 5L, 12345L, -123456789L, Long.MAX_VALUE, Long.MIN_VALUE).forEach {
            assertEquals(money(it), money(it, "PHP"))
            assertEquals(amountText(it), amountText(it, "PHP"))
        }
        assertEquals("1234.50", padCents("1234.5", "PHP"))
        assertEquals(0L, parseFeeMinor("0.00"))
        assertNull(parseFeeMinor("0.001"))
        assertEquals("₱1,234.50", money(123450L))
    }
}
