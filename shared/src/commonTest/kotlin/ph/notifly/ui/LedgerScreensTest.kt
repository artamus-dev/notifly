package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import ph.notifly.domain.model.AccountType

class LedgerScreensTest {
    @Test
    fun accountTypeSaverRestoresKnownNames() {
        for (name in AccountType.entries.map { it.name }) {
            assertEquals(AccountType.valueOf(name), AccountTypeSaver.restore(name))
        }
    }

    @Test
    fun accountTypeSaverFallsBackToWalletOnUnknownNames() {
        assertEquals(AccountType.WALLET, AccountTypeSaver.restore("nonsense"))
        assertEquals(AccountType.WALLET, AccountTypeSaver.restore("bank"))
    }

    @Test
    fun stringSetSaverRestoresLists() {
        assertEquals(setOf("a", "b", "c"), StringSetSaver.restore(listOf("a", "b", "c")))
        assertEquals(emptySet<String>(), StringSetSaver.restore(emptyList()))
    }
}
