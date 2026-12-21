package ph.notifly.ui

import ph.notifly.domain.model.*
import kotlin.test.*

class CurrencyEntryTest {
    @Test fun cardsAreAlwaysPesosAndOtherTypesKeepTheirPick() {
        assertEquals("PHP", accountCurrency(AccountType.CARD, "USD"))
        assertEquals("USD", accountCurrency(AccountType.BANK, "USD"))
        assertEquals("JPY", accountCurrency(AccountType.WALLET, "JPY"))
        assertEquals("PHP", accountCurrency(AccountType.BANK, "XXX"))
    }

    @Test fun balancesParseAtTheAccountCurrencyScale() {
        assertEquals(-123_456L, balanceInput("-1234.56", "USD"))
        assertEquals(0L, balanceInput("0", "JPY"))
        assertEquals(1200L, balanceInput("1200", "JPY"))
        assertNull(balanceInput("12.5", "JPY"))
        assertEquals(1_234L, balanceInput("1.234", "KWD"))
        assertNull(balanceInput("1.234", "PHP"))
    }

    @Test fun editorReadsAmountsAtTheChosenAccountsCurrency() {
        val usd = Account(2, "Dollars", AccountType.BANK, currency = "USD")
        val yen = Account(3, "Yen", AccountType.BANK, currency = "JPY")
        val state = EditorState(accounts = listOf(Account(1, "Wallet", AccountType.WALLET), usd, yen))
        assertEquals("PHP", state.copy(accountId = 1).currency)
        assertEquals("USD", state.copy(accountId = 2).currency)
        assertEquals("JPY", state.copy(accountId = 3).currency)
        assertEquals("PHP", state.currency)
        assertEquals("Enter an amount above zero, as a whole number.", amountProblem("JPY"))
        assertEquals("Enter an amount above zero, with at most two decimal places.", amountProblem("USD"))
        assertEquals("Use a whole number.", decimalLimit("JPY"))
    }
}
