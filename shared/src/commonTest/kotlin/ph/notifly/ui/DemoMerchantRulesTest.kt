package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.domain.model.MerchantMatch
import ph.notifly.domain.model.MerchantRule
import ph.notifly.domain.model.MerchantRuleSource
import ph.notifly.domain.model.TransactionType
import kotlin.test.Test
import kotlin.test.assertEquals

class DemoMerchantRulesTest {
    private fun rule(accountId: Long?, sourceApp: String?) = MerchantRule(pattern = "sample diner", match = MerchantMatch.EXACT,
        type = TransactionType.EXPENSE, categoryId = 1, source = MerchantRuleSource.MANUAL, accountId = accountId, sourceApp = sourceApp)

    @Test fun oneMerchantKeepsARulePerAppAndResavingAnAppReplacesItsRule() = runTest {
        val rules = DemoMerchantRules()
        rules.save(rule(null, null))
        rules.save(rule(1, "com.gcash"))
        rules.save(rule(2, "com.maya"))
        rules.save(rule(3, "com.maya"))
        assertEquals(mapOf(null to null, "com.gcash" to 1L, "com.maya" to 3L),
            rules.observe().first().associate { it.sourceApp to it.accountId })
        assertEquals(3, rules.observe().first().size)
    }
}
