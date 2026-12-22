package ph.notifly.data.parser

import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.resolveStatementCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CardStatementParserTest {
    private val parser = CardStatementParser()
    private val posted = LocalDate(2030, 10, 10)

    private fun parse(body: String) = parser.parse(body, posted)

    @Test fun fullNoticeFillsEveryFigure() {
        assertEquals(StatementNotice(LocalDate(2030, 10, 5), 1_248_050, 62_403, LocalDate(2030, 10, 25)),
            parse("Your BPI credit card statement dated Oct 5, 2030 is ready. Total amount due: PHP 12,480.50. Minimum amount due: PHP 624.03. Due date: Oct 25, 2030."))
    }

    @Test fun minimumDueAloneIsEnoughAndTheTotalStaysMissing() {
        val notice = assertNotNull(parse("Your statement dated Oct 1 is ready. Total PHP 20,000.00. Minimum amount due PHP 1,000.00 due 10/25/2030."))
        assertNull(notice.closingBalanceMinor)
        assertEquals(100_000L, notice.minimumDueMinor)
        assertEquals(LocalDate(2030, 10, 1), notice.closingOn)
        assertEquals(LocalDate(2030, 10, 25), notice.dueOn)
    }

    @Test fun anAmountMustFollowItsOwnLabel() {
        val notice = assertNotNull(parse("Card statement: Total amount due: see app. Minimum amount due PHP 1,000.00."))
        assertNull(notice.closingBalanceMinor)
        assertEquals(100_000L, notice.minimumDueMinor)
        assertNull(parse("Card statement ready. Total amount due and minimum amount due: PHP 5,000.00 and PHP 250.00."))
        assertNull(parse("Card statement ready. Total and minimum amount due: PHP 5,000.00 and PHP 250.00."))
        assertNull(parse("Card statement ready. Remaining amount due PHP 300.00. Overdue amount due PHP 50.00."))
    }

    @Test fun aMinimumIsNeverReadAsTheTotal() {
        listOf("Minimum payment amount due", "Minimum monthly amount due", "Minimum required amount due", "Min. amt. due", "Minimum payment").forEach {
            val notice = assertNotNull(parse("Card statement ready. $it: PHP 500.00."), it)
            assertNull(notice.closingBalanceMinor, it)
            assertEquals(50_000L, notice.minimumDueMinor, it)
        }
        listOf("Minimum late fee amount due", "Past monthly amount due", "Installment amount due").forEach {
            assertNull(parse("Card statement ready. $it: PHP 500.00."), it)
        }
    }

    @Test fun joinedLabelsKeepTheirOwnAmountsButNeverShareOne() {
        listOf("Total amount due is PHP 5,000.00 and minimum amount due is PHP 500.00.",
            "The minimum amount due is PHP 500.00 and the total amount due is PHP 5,000.00.").forEach {
            val notice = assertNotNull(parse("Card statement ready. $it"), it)
            assertEquals(500_000L, notice.closingBalanceMinor, it)
            assertEquals(50_000L, notice.minimumDueMinor, it)
        }
        listOf("The total and the minimum amount due: PHP 5,000.00 and PHP 500.00.", "Total amount due, minimum amount due: PHP 5,000.00, PHP 500.00.",
            "Minimum amount due / Total amount due: PHP 500.00 / PHP 5,000.00.",
            "Total Amount Due:\nMinimum Amount Due:\nPHP 5,000.00\nPHP 500.00", "Total Amount Due Minimum Amount Due PHP 5,000.00 PHP 500.00").forEach { assertNull(parse("Card statement ready. $it"), it) }
    }

    @Test fun conflictingForeignAndCreditAmountsStayMissing() {
        assertNull(parse("Card statement. Total amount due PHP 5,000.00. Total amount due PHP 6,000.00."))
        assertNull(parse("Card statement. Total amount due USD 50.00."))
        listOf(": -PHP", ": - PHP", " is - PHP", " -PHP", " - -PHP").forEach { assertNull(parse("Card statement. Total amount due$it 500.00."), it) }
        assertEquals(50_000L, parse("Card statement. Total amount due - PHP 500.00.")?.closingBalanceMinor, "a dash after the label only separates")
        assertNull(parse("Card statement. Total amount due PHP 500.00 CR."))
        assertEquals(500_000L, parse("Card statement. Total amount due PHP 5,000.00. Your total amount due is PHP 5,000.00.")?.closingBalanceMinor)
    }

    @Test fun zeroIsARealBalance() {
        val notice = assertNotNull(parse("Your Visa e-statement is ready. Total Amount Due - PHP 0.00, Min. Payment Due - PHP 0.00"))
        assertEquals(0L, notice.closingBalanceMinor)
        assertEquals(0L, notice.minimumDueMinor)
    }

    @Test fun onlyLabeledDatesCount() {
        val notice = assertNotNull(parse("Oct 7: your card statement is ready. Total amount due PHP 5,000.00."))
        assertNull(notice.closingOn)
        assertNull(notice.dueOn)
        assertNull(parse("Card statement dated Nov 1, 2030. Total amount due PHP 5,000.00.")?.closingOn, "a closing date can't follow the notice")
    }

    @Test fun datesWithoutAYearResolveAroundThePostedDay() {
        val notice = assertNotNull(parser.parse("Card statement dated Dec 28. Statement balance PHP 5,000.00, pay on or before Jan 18.", LocalDate(2031, 1, 3)))
        assertEquals(LocalDate(2030, 12, 28), notice.closingOn)
        assertEquals(LocalDate(2031, 1, 18), notice.dueOn)
    }

    @Test fun otherNoticesAreNotStatements() {
        listOf(
            "Your credit card statement is ready. View it in the app.",
            "You spent PHP 500.00 at SHOP with your card. It will appear on your next statement.",
            "We received your payment of PHP 5,000.00 for your card statement. Total amount due PHP 0.00.",
            "Payment of PHP 5,000.00 to your credit card was successful. Total amount due PHP 100.00. Statement Oct 5.",
            "Your Meralco statement: total amount due PHP 2,410.00, due Oct 25.",
            "Your loan statement: minimum amount due PHP 2,410.00, due Oct 25.",
            "Spend a minimum amount of PHP 500.00 on your card and earn points.",
            "",
        ).forEach { assertNull(parse(it), it) }
        // The usual disclaimer doesn't report a payment.
        assertNotNull(parse("Card statement: total amount due PHP 5,000.00. If you have already paid, disregard this."))
    }

    private val app = "bank.app"
    private fun card(id: Long, lastFour: String? = null, linked: Boolean = true, primary: Boolean = false) =
        Account(id, "[TEST] Card $id", AccountType.CARD, cardType = "Visa", lastFour = lastFour,
            linkedApps = if (linked) setOf(app) else emptySet(), primaryApps = if (primary) setOf(app) else emptySet())
    private fun resolve(body: String, vararg accounts: Account) = resolveStatementCard(accounts.toList(), app, body)?.id

    @Test fun aStatementGoesToTheOneCardItCanBe() {
        val savings = Account(9, "[TEST] Savings", AccountType.BANK, linkedApps = setOf(app), primaryApps = setOf(app))
        assertEquals(1, resolve("Your card statement is ready.", card(1), savings))
        assertEquals(2, resolve("Statement for card ending in 2222.", card(1, "1111"), card(2, "2222")))
        assertEquals(2, resolve("Statement for Visa ending 2222.", card(1, "1111"), card(2, "2222", linked = false)))
    }

    @Test fun anUnclearCardIsNeverGuessed() {
        assertNull(resolve("Your card statement is ready.", card(1, primary = true), card(2)), "the primary card is a guess here")
        assertNull(resolve("Statement for card ending in 9999.", card(1, "1111")))
        assertNull(resolve("Statement for Visa ending 9999.", card(1, "1111")))
        assertNull(resolve("Your card statement is ready.", card(1, linked = false)))
        assertNull(resolve("Your card statement is ready.", card(1).copy(archived = true)))
    }
}
