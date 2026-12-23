package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class RoutineNotificationsTest {
    private val monday = LocalDate(2026, 10, 19)
    private val settings = NotificationSettings(reviewReminders = true, budgetAlerts = true, weeklySummary = true)
    private fun row(minor: Long = 8000, status: TransactionStatus = TransactionStatus.CONFIRMED,
                    at: String = "2026-10-15T04:00:00Z", type: TransactionType = TransactionType.EXPENSE,
                    category: String = "Food", fee: Long = 0) = Transaction(title = "[TEST]", amountMinor = minor,
        type = type, status = status, category = category, occurredAt = Instant.parse(at), sourceApp = null,
        captureId = null, accountId = 1, feeMinor = fee)
    private fun notice(rows: List<Transaction> = emptyList(), config: NotificationSettings = settings,
                       today: LocalDate = monday, lastDay: String? = null, lastWeek: String? = null,
                       sent: Set<String> = emptySet(), categories: List<Category> = emptyList(),
                       groups: List<BudgetGroup> = emptyList(), finance: FinancialConfiguration = FinancialConfiguration(10000),
                       drafts: List<CapturedDraft> = emptyList(), quiet: Boolean = false,
                       available: Set<RoutineNotificationKind> = RoutineNotificationKind.entries.toSet(),
                       paySchedule: PaySchedule? = null) =
        routineNotification(config, today, TimeZone.UTC, rows, drafts, categories, groups, finance, lastDay, lastWeek, sent, quiet, available, paySchedule)

    @Test fun settingsSummaryCountsEnabledTypesAndShowsBlockedState() {
        assertEquals("All off", notificationSummary(null, NotificationSettings(), allowed = true))
        assertEquals("4 of 9 on · Daily at 18:00", notificationSummary(1, settings, allowed = true))
        assertEquals("Blocked in Android settings · 3 of 9 on", notificationSummary(null, settings, allowed = false))
        assertEquals("2 of 9 on", notificationSummary(0, NotificationSettings(goalReminders = true), allowed = true))
    }

    private val now = Instant.parse("2026-10-19T10:00:00Z")
    private fun capture(id: Long, age: kotlin.time.Duration) = RawCapture(id = id, sourceApp = "[TEST]", capturedAt = now - age,
        body = "[TEST] text", result = CaptureResult.NEEDS_REVIEW, reason = "[TEST]")
    private fun expiryNotice(expiring: ExpiringReviews, config: NotificationSettings = NotificationSettings(logExpiryReminders = true),
                             last: String? = null) =
        routineNotification(config, monday, TimeZone.UTC, listOf(row()), emptyList(), emptyList(), emptyList(), FinancialConfiguration(10000),
            null, null, emptySet(), false, expiring = expiring, lastLogExpiryDate = last)

    @Test fun logEntriesWarnOnlyInTheirLastSevenDays() {
        assertNull(capture(1, 23.days - 1.minutes).expiringInDays(now, 30))
        assertEquals(7, capture(1, 23.days).expiringInDays(now, 30))
        assertEquals(1, capture(1, 30.days - 1.minutes).expiringInDays(now, 30))
        assertEquals(0, capture(1, 30.days).expiringInDays(now, 30))
        assertEquals(0, capture(1, 40.days).expiringInDays(now, 30))
        assertNull(capture(1, 40.days).copy(body = null).expiringInDays(now, 30))
    }

    @Test fun shortRetentionWarnsOnlyInItsLastQuarter() {
        assertEquals(listOf(2, 4, 7, 7, 7), RawCapture.RETENTION_CHOICES.map(RawCapture::expiryNoticeDays))
        assertNull(capture(1, 4.days).expiringInDays(now, 7))
        assertEquals(2, capture(1, 5.days).expiringInDays(now, 7))
    }

    @Test fun expiringReviewsCountsOnlyPendingItemsWithAnExpiringEntry() {
        val log = listOf(capture(1, 25.days), capture(2, 2.days))
        val pending = row(status = TransactionStatus.NEEDS_REVIEW)
        val draft = CapturedDraft(captureId = 1, title = "[TEST]", amountMinor = 1, type = TransactionType.EXPENSE, inbound = false, occurredAt = now, sourceApp = "[TEST]")
        val bill = Bill(name = "[TEST]", amountMinor = 1, startsOn = monday, repeat = BillRepeat.ONCE, status = TransactionStatus.NEEDS_REVIEW, captureId = 1, createdAt = now)
        assertEquals(ExpiringReviews(drafts = 1, transactions = 1, bills = 1), expiringReviews(log,
            listOf(pending.copy(captureId = 1), pending.copy(captureId = 2), pending.copy(captureId = 9), pending, row().copy(captureId = 1)),
            listOf(draft, draft.copy(captureId = 2), draft.copy(captureId = null)),
            listOf(bill, bill.copy(status = TransactionStatus.CONFIRMED)), now))
    }

    @Test fun logExpiryNeedsManyItemsAndOpensTheLargestQueue() {
        assertNull(expiryNotice(ExpiringReviews(drafts = 4)))
        val result = assertNotNull(expiryNotice(ExpiringReviews(drafts = 3, bills = 2)))
        assertEquals(RoutineNotificationKind.LOG_EXPIRY, result.kind)
        assertTrue(result.title.startsWith("5 items"))
        assertEquals("account-review", result.route)
        assertEquals("bill-review", assertNotNull(expiryNotice(ExpiringReviews(drafts = 1, bills = 4))).route)
        assertEquals("transactions?filter=review", assertNotNull(expiryNotice(ExpiringReviews(transactions = 5))).route)
        assertNull(expiryNotice(ExpiringReviews(drafts = 9), config = NotificationSettings()))
    }

    @Test fun logExpiryWaitsThreeDaysAndComesAfterTheSummaryAndBudgets() {
        val many = ExpiringReviews(drafts = 9)
        assertNull(expiryNotice(many, last = "2026-10-17"))
        assertNotNull(expiryNotice(many, last = "2026-10-16"))
        val all = settings.copy(logExpiryReminders = true)
        assertEquals(RoutineNotificationKind.SUMMARY, assertNotNull(expiryNotice(many, all)).kind)
        assertEquals(RoutineNotificationKind.BUDGET, assertNotNull(expiryNotice(many, all.copy(weeklySummary = false))).kind)
        assertEquals(RoutineNotificationKind.LOG_EXPIRY, assertNotNull(expiryNotice(many, all.copy(weeklySummary = false, budgetAlerts = false))).kind)
    }

    @Test fun offAndEmptyLedgerStayQuiet() {
        assertNull(notice(listOf(row()), config = NotificationSettings()))
        assertNull(notice())
    }

    @Test fun weeklyUsesPreviousCompletedWeekAndMasksAmounts() {
        val rows = listOf(row(), row(2000, at = "2026-10-18T23:59:00Z"), row(9000, at = "2026-10-19T00:00:00Z"),
            row(5000, status = TransactionStatus.NEEDS_REVIEW), row(5000, at = "2026-10-11T23:59:00Z"))
        val result = assertNotNull(notice(rows))
        assertEquals(RoutineNotificationKind.SUMMARY, result.kind)
        assertEquals("2026-10-12", result.summaryWeek)
        assertEquals("weekly-summary?week=2026-10-12", result.route)
        assertTrue(result.text.contains(money(10000)))
        assertTrue(result.text.contains("1 transaction needs review"))
        assertFalse(assertNotNull(notice(rows, quiet = true)).text.contains(money(10000)))
    }

    @Test fun summaryDayCatchesUpAndDoesNotRepeatSameWeek() {
        val config = settings.copy(summaryDay = 3, budgetAlerts = false, reviewReminders = false)
        assertNull(notice(listOf(row()), config))
        assertNotNull(notice(listOf(row()), config, today = LocalDate(2026, 10, 22)))
        assertNull(notice(listOf(row()), config, today = LocalDate(2026, 10, 23), lastWeek = "2026-10-12"))
    }

    @Test fun allRoutineTypesShareTheDailyCapEvenAfterClockMovesBack() {
        assertNull(notice(listOf(row()), lastDay = "2026-10-19"))
        assertNull(notice(listOf(row()), lastDay = "2026-10-20"))
        assertNotNull(notice(listOf(row()), lastDay = "2026-10-18"))
    }

    @Test fun thresholdCeilsMinorUnitsWithoutOverflow() {
        assertEquals(81, budgetThresholdMinor(101, 80))
        assertEquals(1, budgetThresholdMinor(1, 80))
        assertEquals(Long.MAX_VALUE, budgetThresholdMinor(Long.MAX_VALUE, 100))
        assertEquals(7_378_697_629_483_820_646L, budgetThresholdMinor(Long.MAX_VALUE, 80))
    }

    @Test fun budgetCountsConfirmedOnlyAndNotFutureSpending() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        assertNull(notice(listOf(row(7999), row(90000, TransactionStatus.NEEDS_REVIEW), row(90000, at = "2026-10-20T00:00:00Z")), config))
        assertEquals(RoutineNotificationKind.BUDGET, assertNotNull(notice(listOf(row()), config)).kind)
        assertNull(notice(listOf(row()), config, finance = FinancialConfiguration()))
    }

    @Test fun budgetAlertCopyNamesThePeriodLimit() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        assertEquals("1 budget has reached 80% of this period's limit in confirmed spending.", assertNotNull(notice(listOf(row()), config)).text)
        val categories = listOf(Category(1, "Food", TransactionType.EXPENSE, budgetMinor = 10000))
        assertEquals("2 budgets have reached 80% of this period's limit in confirmed spending.",
            assertNotNull(notice(listOf(row()), config, categories = categories)).text)
    }

    @Test fun weeklyBudgetPeriodKeysByWeekStartAndCountsOnlyThisWeek() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        val finance = FinancialConfiguration(10000, period = BudgetPeriod(BudgetCadence.WEEKLY, monday))
        val thursday = LocalDate(2026, 10, 22)
        assertNull(notice(listOf(row(8000, at = "2026-10-15T04:00:00Z"), row(7999, at = "2026-10-20T04:00:00Z")), config, today = thursday, finance = finance))
        val result = assertNotNull(notice(listOf(row(8000, at = "2026-10-15T04:00:00Z"), row(8000, at = "2026-10-20T04:00:00Z")),
            config, today = thursday, finance = finance))
        assertEquals(setOf("2026-10-19:monthly:80"), result.budgetKeys)
    }

    @Test fun calendarMonthDefaultKeepsFirstOfMonthKeys() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        assertEquals(setOf("2026-10-01:monthly:80"), assertNotNull(notice(listOf(row()), config)).budgetKeys)
    }

    @Test fun surplusRolloverRaisesEffectiveLimitForAlerts() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        val categories = listOf(Category(1, "Food", TransactionType.EXPENSE, budgetMinor = 10000,
            rollover = Rollover(RolloverPolicy.SURPLUS, LocalDate(2026, 10, 1), 5000)))
        assertNull(notice(listOf(row(11000)), config, categories = categories, finance = FinancialConfiguration()))
        val result = assertNotNull(notice(listOf(row(12000)), config, categories = categories, finance = FinancialConfiguration()))
        assertEquals(setOf("2026-10-01:category:1:80"), result.budgetKeys)
    }

    @Test fun payPeriodCadenceUsesPassedPaySchedule() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        val finance = FinancialConfiguration(10000, period = BudgetPeriod(BudgetCadence.PAY_SCHEDULE))
        val schedule = PaySchedule.MonthDays(listOf(10, 25), WeekendRule.AS_SCHEDULED)
        assertNull(notice(listOf(row(8000, at = "2026-10-05T04:00:00Z")), config, finance = finance, paySchedule = schedule))
        val result = assertNotNull(notice(listOf(row(8000, at = "2026-10-15T04:00:00Z")), config, finance = finance, paySchedule = schedule))
        assertEquals(setOf("2026-10-10:monthly:80"), result.budgetKeys)
    }

    @Test fun categoryChildrenAndBudgetGroupsReuseRolledUpSpending() {
        val categories = listOf(Category(1, "Food", TransactionType.EXPENSE, budgetMinor = 10000),
            Category(2, "Coffee", TransactionType.EXPENSE, parentId = 1))
        val result = assertNotNull(notice(listOf(row(category = "Coffee")), settings.copy(weeklySummary = false),
            categories = categories, groups = listOf(BudgetGroup(3, "Essentials", fixedLimitMinor = 10000, categoryIds = setOf(1)))))
        assertEquals(setOf("2026-10-01:monthly:80", "2026-10-01:category:1:80", "2026-10-01:group:3:80"), result.budgetKeys)
    }

    @Test fun budgetOnlyAlertsOncePerThresholdAndMonthAndAllowsReviewsAfterward() {
        val config = settings.copy(weeklySummary = false)
        val keys = assertNotNull(notice(listOf(row()), config)).budgetKeys!!
        assertNull(notice(listOf(row()), config, sent = keys))
        assertEquals(RoutineNotificationKind.BUDGET, assertNotNull(notice(listOf(row(10000)), config.copy(budgetPercent = 100), sent = keys)).kind)
        assertEquals(RoutineNotificationKind.BUDGET, assertNotNull(notice(listOf(row(at = "2026-11-01T00:00:00Z")), config,
            today = LocalDate(2026, 11, 1), sent = keys)).kind)
        assertEquals(RoutineNotificationKind.REVIEW, assertNotNull(notice(listOf(row(), row(status = TransactionStatus.NEEDS_REVIEW)), config, sent = keys)).kind)
    }

    @Test fun feesCountButTransferPrincipalDoesNot() {
        val config = settings.copy(weeklySummary = false, reviewReminders = false)
        assertNull(notice(listOf(row(100000, type = TransactionType.TRANSFER)), config))
        assertNotNull(notice(listOf(row(100000, type = TransactionType.TRANSFER, fee = 8000)), config))
    }

    @Test fun blockedKindsDoNotConsumeBudgetOrPreventOtherKinds() {
        val review = row(status = TransactionStatus.NEEDS_REVIEW)
        assertNull(notice(listOf(row(), review), available = emptySet()))
        assertEquals(RoutineNotificationKind.REVIEW, assertNotNull(notice(listOf(row(), review), available = setOf(RoutineNotificationKind.REVIEW))).kind)
    }

    @Test fun unassignedDraftsAreReviewableButNeverBudgetSpending() {
        val draft = CapturedDraft(title = "[TEST]", amountMinor = 90000, type = TransactionType.EXPENSE,
            inbound = false, occurredAt = Instant.parse("2026-10-15T04:00:00Z"), sourceApp = "test.app")
        val result = assertNotNull(notice(config = settings.copy(weeklySummary = false), drafts = listOf(draft)))
        assertEquals(RoutineNotificationKind.REVIEW, result.kind)
        assertEquals("account-review", result.route)
    }
}
