package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class WeeklySummaryTest {
    private val week = LocalDate(2026, 10, 12)
    private fun row(minor: Long, at: String, category: String = "Food", type: TransactionType = TransactionType.EXPENSE,
                    status: TransactionStatus = TransactionStatus.CONFIRMED, account: Long = 1, to: Long? = null, fee: Long = 0) =
        Transaction(title = "[TEST]", amountMinor = minor, type = type, status = status, category = category,
            occurredAt = Instant.parse(at), sourceApp = null, captureId = null, accountId = account, toAccountId = to, feeMinor = fee)
    private fun account(id: Long, name: String = "[TEST] $id", archived: Boolean = false) =
        Account(id = id, name = name, type = AccountType.BANK, archived = archived)
    private fun record(account: Long, day: String, reconciled: Boolean = true, changed: Boolean = false, id: Long = 1) =
        ReconciliationRecord(id = id, accountId = account, accountType = "BANK", anchorMinor = 0, anchorMillis = 0, startMillis = 0,
            endMillis = LocalDate.parse(day).toEpochDays() * 86_400_000L, day = day, zone = "UTC", externalMinor = 0, ledgerMinor = 0,
            evidence = emptyList(), matchedIds = emptySet(), reconciled = reconciled, changed = changed)
    private fun summary(rows: List<Transaction>, accounts: List<Account> = emptyList(), records: List<ReconciliationRecord> = emptyList()) =
        weeklySummary(rows, rows, accounts, records, week, TimeZone.UTC)

    @Test fun lastCompletedWeekIsThePreviousMondayToSunday() {
        assertEquals(week, lastCompletedWeek(LocalDate(2026, 10, 19)))
        assertEquals(week, lastCompletedWeek(LocalDate(2026, 10, 25)))
    }

    @Test fun categoryChangesAreExactAndRankedByMovement() {
        val rows = listOf(
            row(10_000, "2026-10-13T01:00:00Z"), row(4_000, "2026-10-06T01:00:00Z"),            // Food +60.00
            row(1_000, "2026-10-14T01:00:00Z", "Rides"),                                             // Rides new
            row(9_000, "2026-10-07T01:00:00Z", "Bills"),                                             // Bills dropped to zero
            row(500, "2026-10-15T01:00:00Z", "Coffee"), row(500, "2026-10-08T01:00:00Z", "Coffee"), // unchanged
            row(700, "2026-10-14T01:00:00Z", "Pending", status = TransactionStatus.NEEDS_REVIEW),
            row(800, "2026-10-19T00:00:00Z", "Later"),
        )
        val s = summary(rows)
        assertEquals(11_500, s.week.spent)
        assertEquals(13_500, s.previous.spent)
        assertEquals(listOf(WeeklyChange("Bills", 0, 9_000), WeeklyChange("Food", 10_000, 4_000), WeeklyChange("Rides", 1_000, 0)), s.changes)
        assertNull(s.fees)
        assertEquals("₱60.00 more than the week before", changeText(s.changes[1]))
        assertEquals("New this week", changeText(s.changes[2]))
        assertEquals("None this week, ₱90.00 the week before", changeText(s.changes[0]))
    }

    @Test fun transferFeesAreReportedSeparatelyFromCategoryChanges() {
        val s = summary(listOf(row(50_000, "2026-10-13T01:00:00Z", type = TransactionType.TRANSFER, to = 2, fee = 1_500),
            row(50_000, "2026-10-06T01:00:00Z", type = TransactionType.TRANSFER, to = 2, fee = 2_500)))
        assertEquals(WeeklyChange(TRANSFER_FEES, 1_500, 2_500), s.fees)
        assertTrue(s.changes.isEmpty())
        assertEquals("₱10.00 less than the week before", changeText(s.fees!!))
    }

    @Test fun remindersCoverUnresolvedRecordsAndActiveAccountsOnly() {
        val rows = listOf(row(1_000, "2026-10-13T01:00:00Z", account = 1), row(1_000, "2026-10-13T01:00:00Z", account = 2),
            row(1_000, "2026-10-13T01:00:00Z", type = TransactionType.TRANSFER, account = 3, to = 4),
            row(1_000, "2026-10-13T01:00:00Z", account = 6, status = TransactionStatus.NEEDS_REVIEW))
        val accounts = listOf(account(1, "A"), account(2, "B"), account(3, "C"), account(4, "D"), account(5, "E"), account(6, "F"),
            account(7, "G", archived = true))
        val records = listOf(record(2, "2026-10-01"), record(3, "2026-09-01"), record(4, "2026-09-30", changed = true),
            record(5, "2026-08-01", reconciled = false), record(7, "2026-08-01", reconciled = false))
        val reminders = summary(rows, accounts, records).reminders.map { it.account.name to it.reason }
        assertEquals(listOf("A" to ReconcileReason.NEVER, "C" to ReconcileReason.STALE, "D" to ReconcileReason.CHANGED,
            "E" to ReconcileReason.UNRESOLVED), reminders)
        assertEquals("Used this week; last compared over 30 days ago on Sep 1 2026",
            reminderText(ReconcileReminder(account(3), ReconcileReason.STALE, LocalDate(2026, 9, 1))))
        assertEquals("Last comparison is unresolved", reminderText(ReconcileReminder(account(5), ReconcileReason.UNRESOLVED, null)))
    }

    @Test fun latestRecordDecidesTheReminder() {
        val accounts = listOf(account(1))
        val records = listOf(record(1, "2026-09-01", reconciled = false, id = 1), record(1, "2026-10-10", id = 2))
        assertTrue(summary(listOf(row(1_000, "2026-10-13T01:00:00Z")), accounts, records).reminders.isEmpty())
    }

    @Test fun weeklySummaryLedgerLinksRoundTrip() {
        val name = "Food & drinks: out?"
        val link = "category:2026-10-12:2026-10-18:$name"
        assertEquals(TransactionFilters(types = setOf(TransactionType.EXPENSE), categories = setOf(name), dates = week..LocalDate(2026, 10, 18)), ledgerLinkFilters(link))
        assertEquals("Food%20%26%20drinks%3A%20out%3F", routeValue(name))
        assertEquals("caf%C3%A9", routeValue("café"))
        assertEquals(TransactionFilters(types = setOf(TransactionType.TRANSFER), dates = week..LocalDate(2026, 10, 18)),
            ledgerLinkFilters("transfers:2026-10-12:2026-10-18"))
        assertEquals(TransactionFilters(), ledgerLinkFilters("transfers:2026-10-18:2026-10-12"))
        assertEquals(TransactionFilters(), ledgerLinkFilters("category:2026-10-12:2026-10-18:"))
    }
}
