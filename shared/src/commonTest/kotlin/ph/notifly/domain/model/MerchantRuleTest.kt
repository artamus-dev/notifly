package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MerchantRuleTest {
    private val expense = TransactionType.EXPENSE
    private val active = setOf(1L, 2L, 3L)

    private fun manual(
        pattern: String,
        categoryId: Long,
        match: MerchantMatch = MerchantMatch.CONTAINS,
        type: TransactionType = expense,
        enabled: Boolean = true,
    ) = MerchantRule(pattern = pattern, match = match, type = type, categoryId = categoryId,
        source = MerchantRuleSource.MANUAL, enabled = enabled)

    private fun learned(
        pattern: String,
        categoryId: Long,
        settled: Boolean = true,
        enabled: Boolean = true,
    ) = MerchantRule(pattern = pattern, match = MerchantMatch.EXACT, type = expense, categoryId = categoryId,
        source = MerchantRuleSource.LEARNED, enabled = enabled, settled = settled, candidateId = categoryId,
        streak = LEARN_STREAK, learnedAtMillis = 100L)

    private fun match(rules: List<MerchantRule>, title: String = "Jollibee", type: TransactionType = expense) =
        rules.matchFor(title, type, active)

    private fun foundCategory(result: RuleMatch): Long = assertIs<RuleMatch.Found>(result).rule.categoryId

    @Test fun normalizeFoldsCollapsesAndTrims() {
        assertEquals("jollibee foods", normalizeMerchant("  Jollibee   Foods, "))
        assertEquals("7-eleven 1234", normalizeMerchant("7-ELEVEN 1234"))
    }

    @Test fun merchantKeyIsNullForBlankAndFallbackTitles() {
        assertNull(merchantKey("   "))
        assertNull(merchantKey("Payment from GCash"))
        assertNull(merchantKey("PAYMENT FROM GCASH"))
        assertNull(merchantKey("payment from gcash"))
        assertEquals("jollibee", merchantKey("Jollibee"))
    }

    @Test fun manualBeatsLearned() {
        assertEquals(1L, foundCategory(match(listOf(learned("jollibee", 3), manual("jol", 1)))))
    }

    @Test fun learnedAloneMatchesWhenSettled() {
        assertEquals(3L, foundCategory(match(listOf(learned("jollibee", 3)))))
    }

    @Test fun longestManualPatternWins() {
        assertEquals(2L, foundCategory(match(listOf(manual("jolli", 1), manual("jollibee", 2)))))
    }

    @Test fun manualExactBeatsContainsAtEqualLength() {
        val rules = listOf(manual("jollibee", 2), manual("jollibee", 1, MerchantMatch.EXACT))
        assertEquals(1L, foundCategory(match(rules)))
    }

    @Test fun equallyLongManualRulesConflictOnlyWhenCategoriesDiffer() {
        val conflict = match(listOf(manual("jollibee", 1), manual("jollibee", 2)))
        assertEquals(2, assertIs<RuleMatch.Conflict>(conflict).rules.size)
        assertEquals(1L, foundCategory(match(listOf(manual("jollibee", 1), manual("jollibee", 1)))))
    }

    @Test fun ineligibleRulesAreIgnored() {
        assertEquals(RuleMatch.None, match(listOf(manual("jollibee", 1, enabled = false))))
        assertEquals(RuleMatch.None, match(listOf(learned("jollibee", 1, settled = false))))
        assertEquals(RuleMatch.None, match(listOf(learned("jollibee", 1, enabled = false))))
        assertEquals(RuleMatch.None, match(listOf(manual("jollibee", 1, type = TransactionType.INCOME))))
        assertEquals(RuleMatch.None, match(listOf(manual("jollibee", 99))))
        assertEquals(RuleMatch.None, match(listOf(manual("gcash", 1)), title = "Payment from GCash"))
    }

    @Test fun learnStepWithoutExistingRule() {
        assertNull(learnStep(null, "jollibee", expense, null, 50L))
        val first = assertNotNull(learnStep(null, "jollibee", expense, 1L, 50L))
        assertEquals(MerchantRuleSource.LEARNED, first.source)
        assertEquals("jollibee", first.pattern)
        assertEquals(MerchantMatch.EXACT, first.match)
        assertFalse(first.settled)
        assertEquals(1, first.streak)
        assertEquals(1L, first.candidateId)
        assertNull(first.learnedAtMillis)
        assertFalse(first.visible)
    }

    @Test fun secondSameConfirmationSettlesAndShows() {
        val first = assertNotNull(learnStep(null, "jollibee", expense, 1L, 50L))
        val second = assertNotNull(learnStep(first, "jollibee", expense, 1L, 60L))
        assertTrue(second.settled)
        assertEquals(1L, second.categoryId)
        assertEquals(60L, second.learnedAtMillis)
        assertTrue(second.visible)
    }

    @Test fun settledRuleSwitchesOnlyAfterTwoConfirmationsOfNewCategory() {
        val settled = learned("jollibee", 1)
        val challenged = assertNotNull(learnStep(settled, "jollibee", expense, 2L, 200L))
        assertFalse(challenged.settled)
        assertEquals(1L, challenged.categoryId)
        assertEquals(2L, challenged.candidateId)
        assertEquals(1, challenged.streak)
        val switched = assertNotNull(learnStep(challenged, "jollibee", expense, 2L, 300L))
        assertTrue(switched.settled)
        assertEquals(2L, switched.categoryId)
        assertEquals(100L, switched.learnedAtMillis)
    }

    @Test fun unusableCategoryBreaksStreak() {
        val broken = assertNotNull(learnStep(learned("jollibee", 1), "jollibee", expense, null, 200L))
        assertFalse(broken.settled)
        assertEquals(0, broken.streak)
        assertEquals(1L, broken.categoryId)
    }

    @Test fun manualAndDisabledRulesNeverLearn() {
        assertNull(learnStep(manual("jollibee", 1), "jollibee", expense, 2L, 200L))
        assertNull(learnStep(learned("jollibee", 1, enabled = false), "jollibee", expense, 2L, 200L))
    }

    @Test fun repeatingSettledConfirmationChangesNothing() {
        assertNull(learnStep(learned("jollibee", 1), "jollibee", expense, 1L, 200L))
    }

    private fun accountRule(pattern: String, accountId: Long, app: String = "com.maya", match: MerchantMatch = MerchantMatch.CONTAINS) =
        manual(pattern, 1, match).copy(accountId = accountId, sourceApp = app)

    @Test fun accountRuleAppliesOnlyToItsAppAndUsableAccounts() {
        val rules = listOf(accountRule("jollibee", 10))
        assertEquals(10L, rules.accountFor("Jollibee Makati", expense, "com.maya", setOf(10L)))
        assertNull(rules.accountFor("Jollibee Makati", expense, "com.bpi", setOf(10L)))
        assertNull(rules.accountFor("Jollibee Makati", expense, "com.maya", setOf(11L)))
        assertNull(rules.accountFor("Jollibee Makati", TransactionType.INCOME, "com.maya", setOf(10L)))
    }

    @Test fun mostSpecificAccountRuleWinsAndEqualRulesThatDisagreeNameNone() {
        val usable = setOf(10L, 11L)
        assertEquals(11L, listOf(accountRule("jollibee", 10), accountRule("jollibee makati", 11)).accountFor("Jollibee Makati", expense, "com.maya", usable))
        assertEquals(11L, listOf(accountRule("jollibee", 10), accountRule("jollibee", 11, match = MerchantMatch.EXACT)).accountFor("Jollibee", expense, "com.maya", usable))
        assertNull(listOf(accountRule("jollibee", 10), accountRule("jollibee", 11)).accountFor("Jollibee", expense, "com.maya", usable))
    }

    @Test fun disabledAndLearnedRulesNeverNameAnAccount() {
        assertNull(listOf(accountRule("jollibee", 10).copy(enabled = false)).accountFor("Jollibee", expense, "com.maya", setOf(10L)))
        assertNull(listOf(learned("jollibee", 1).copy(accountId = 10, sourceApp = "com.maya")).accountFor("Jollibee", expense, "com.maya", setOf(10L)))
    }
}
