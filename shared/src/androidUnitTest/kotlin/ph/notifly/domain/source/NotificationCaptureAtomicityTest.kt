package ph.notifly.domain.source

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AllowedAppEntity
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.parser.BillReminderParser
import ph.notifly.data.parser.CardStatementParser
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.repository.AllowListRepositoryImpl
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.repository.LedgerRepositoryImpl
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

@RunWith(RobolectricTestRunner::class)
class NotificationCaptureAtomicityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun database() = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val store = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    }

    private fun source(db: AppDatabase, packageLastUpdateTimeMillis: Long = Long.MAX_VALUE) = NotificationTransactionSource(context,
        CaptureRepositoryImpl(db.rawCaptureDao(), database = db), AllowListRepositoryImpl(db.allowedAppDao()),
        ModelNotificationParser(context, NotificationParser(), asset = "absent_model.json"),
        LedgerRepositoryImpl(db.ledgerDao(), AppPreferences(store)), BillReminderParser(), CardStatementParser(), packageLastUpdateTimeMillis = packageLastUpdateTimeMillis)

    private fun event(key: String, app: String, body: String, postedAt: Long, senderLabels: List<String> = emptyList()) =
        NotificationEvent(key, app, postedAt, readSenderLabels = { senderLabels }) { NotificationContent("", body) }

    @Test fun blockedMessagingSenderDropsWholeNotificationAndUntrustedDisplayNamesStayInReview() = runTest {
        val db = database()
        try {
            val packageName = "[TEST] messages"
            db.allowedAppDao().upsert(AllowedAppEntity(packageName, "[TEST] Messages", "Other", listening = true, finance = true))
            db.ledgerDao().saveAccount(Account(1, "[TEST] Wallet", AccountType.WALLET, linkedApps = setOf(packageName)))
            val apps = AllowListRepositoryImpl(db.allowedAppDao())
            apps.setMessagingSettings(packageName, unverifiedSource = true, blockedSenderLabels = listOf("Blocked Person"))
            val source = source(db)
            var blockedContentRead = false
            source.capture(NotificationEvent("blocked", packageName, 1,
                readSenderLabels = { listOf("Friend", "  BLOCKED PERSON ") }) {
                blockedContentRead = true
                NotificationContent("", "PHP 800.00 added to your wallet from ACME CORP.")
            })

            assertFalse(blockedContentRead)
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
            assertTrue(db.transactionDao().all().isEmpty())
            assertEquals(0, db.allowedAppDao().observeAll().first().single().capturedCount)

            source.capture(event("spoofed-display-name", packageName,
                "PHP 800.00 added to your wallet from ACME CORP.", 2, senderLabels = listOf("Bank")))
            val transaction = db.transactionDao().all().single().toDomain()
            assertEquals(ph.notifly.domain.model.TransactionStatus.NEEDS_REVIEW, transaction.status)
            assertEquals(true, apps.observeAll().first().single().unverifiedMessagingSource)
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
        } finally { db.close() }
    }

    @Test fun identifiersSurviveRedactedBodiesAndAmountlessEarlyReturns() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("GCash", "GCash", "Wallet", listening = true, finance = true))
            db.ledgerDao().saveAccount(Account(1, "GCash", AccountType.WALLET, linkedApps = setOf("GCash")))
            val source = source(db)
            val now = Clock.System.now().toEpochMilliseconds()
            source.capture(event("order", "GCash", "Order number: 000123 has shipped.", now))
            source.capture(event("paid", "GCash", "You paid PHP 100.00 to SHOP. Ref: AbC/001.", now))
            source.capture(event("otp", "GCash", "OTP: 123456. Reference: SECRET001.", now))
            val captures = CaptureRepositoryImpl(db.rawCaptureDao()).observeLog().first()
            assertTrue(captures.all { it.body == null })
            assertEquals(listOf("000123"), captures.single { it.fingerprint != null && it.identifiers?.singleOrNull()?.type == ph.notifly.domain.model.IdentifierType.ORDER }.identifiers?.map { it.value })
            assertEquals(1, captures.count { it.identifiers == null })
            val transaction = db.transactionDao().all().single().toDomain()
            assertEquals(listOf("AbC/001"), transaction.identifiers?.map { it.value })
            assertEquals(ph.notifly.domain.model.TransactionStatus.NEEDS_REVIEW, transaction.status)
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
            db.rawCaptureDao().clearLog()
            assertEquals(transaction.identifiers, db.transactionDao().byId(transaction.id)!!.toDomain().identifiers)
        } finally { db.close() }
    }

    @Test fun billCaptureAndItsReceiptCommitTogether() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("Globe", "Globe", "Telco", listening = true, finance = true))
            val notice = event("bill", "Globe", "Your Globe Postpaid bill of PHP 1,499.00 is due on 2026-10-15.", Clock.System.now().toEpochMilliseconds())
            db.useWriterConnection { it.usePrepared("CREATE TRIGGER fail_bill BEFORE INSERT ON bills BEGIN SELECT RAISE(ABORT, 'disk full'); END") { s -> s.step() } }

            assertFails { source(db).capture(notice) }
            // Nothing half-written: no receipt that would make a replay look like a duplicate, no capture, no count.
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
            assertTrue(db.billDao().observeBills().first().isEmpty())
            assertEquals(0, db.allowedAppDao().observeAll().first().single().capturedCount)

            db.useWriterConnection { it.usePrepared("DROP TRIGGER fail_bill") { s -> s.step() } }
            source(db).capture(notice)
            source(db).capture(notice)
            val bill = db.billDao().observeBills().first().single()
            assertEquals(149_900L, bill.amountMinor)
            assertEquals("NEEDS_REVIEW", bill.status)
            assertEquals(1, db.rawCaptureDao().observeLog(null).first().size)
            assertEquals(1, db.allowedAppDao().observeAll().first().single().capturedCount)
        } finally { db.close() }
    }

    private val statementNotice = "Your credit card statement is ready. Total amount due PHP 12,480.50. Minimum amount due PHP 624.03. Due date: October 25, 2030."
    private val statementPosted = LocalDate(2030, 10, 6).atStartOfDayIn(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    private suspend fun AppDatabase.linkCards(vararg cards: Account) {
        allowedAppDao().upsert(AllowedAppEntity("bank", "[TEST] Bank", "Bank", listening = true, finance = true))
        cards.forEach { ledgerDao().saveAccount(it.copy(type = AccountType.CARD, linkedApps = setOf("bank"))) }
    }

    @Test fun aStatementNoticeBecomesADraftForItsCardAndNothingElse() = runTest {
        val db = database()
        try {
            db.linkCards(Account(1, "[TEST] Visa", AccountType.CARD))
            val notice = event("statement", "bank", statementNotice, statementPosted)
            db.useWriterConnection { it.usePrepared("CREATE TRIGGER fail_draft BEFORE INSERT ON card_statement_drafts BEGIN SELECT RAISE(ABORT, 'disk full'); END") { s -> s.step() } }
            assertFails { source(db).capture(notice) }
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
            db.useWriterConnection { it.usePrepared("DROP TRIGGER fail_draft") { s -> s.step() } }

            source(db).capture(notice)
            source(db).capture(notice)
            val draft = db.cardStatementDao().observeDrafts().first().single().toDomain()
            assertEquals(1L, draft.cardAccountId)
            assertEquals(1_248_050L, draft.closingBalanceMinor)
            assertEquals(62_403L, draft.minimumDueMinor)
            assertNull(draft.closingOn)
            assertTrue(db.cardStatementDao().observe().first().isEmpty())
            assertTrue(db.billDao().observeBills().first().isEmpty())
            assertTrue(db.transactionDao().all().isEmpty() && db.ledgerDao().drafts().isEmpty())
            val capture = db.rawCaptureDao().observeLog(null).first().single()
            assertEquals("STATEMENT", capture.result)
            assertNull(capture.body)
            assertEquals(1, db.allowedAppDao().observeAll().first().single().capturedCount)
        } finally { db.close() }
    }

    @Test fun aStatementNoticeForAnUnclearCardIsOnlyLogged() = runTest {
        val db = database()
        try {
            db.linkCards(Account(1, "[TEST] Visa", AccountType.CARD), Account(2, "[TEST] Mastercard", AccountType.CARD))
            source(db).capture(event("statement", "bank", statementNotice, statementPosted))
            assertEquals("STATEMENT", db.rawCaptureDao().observeLog(null).first().single().result)
            assertTrue(db.cardStatementDao().observeDrafts().first().isEmpty())
            assertTrue(db.billDao().observeBills().first().isEmpty())
            assertTrue(db.ledgerDao().drafts().isEmpty())
        } finally { db.close() }
    }

    @Test fun aStatementNoticeWithNoLinkedCardStaysADetectedBill() = runTest {
        val db = database()
        try {
            db.linkCards()
            source(db).capture(event("statement", "bank", statementNotice, statementPosted))
            assertEquals(1_248_050L, db.billDao().observeBills().first().single().amountMinor)
            assertTrue(db.cardStatementDao().observeDrafts().first().isEmpty())
        } finally { db.close() }
    }

    @Test fun identicalNotificationsDeduplicateOnlyForTheSamePostingTime() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("GCash", "GCash", "Wallet", listening = true, finance = true))
            db.ledgerDao().saveAccount(Account(1, "GCash", AccountType.WALLET, linkedApps = setOf("GCash")))
            val source = source(db)
            val body = "PHP 800.00 added to your wallet from ACME CORP."
            source.capture(event("same-key", "GCash", body, 1_800_000_000_000))
            source.capture(event("same-key", "GCash", body, 1_800_000_000_000))
            source.capture(event("same-key", "GCash", body, 1_800_000_000_001))
            assertEquals(2, db.rawCaptureDao().observeLog(null).first().size)
            assertEquals(2, db.transactionDao().all().size)
        } finally { db.close() }
    }

    @Test fun legacyReceiptsSuppressPreUpdateReplayButNewPostingsUseTimestampFingerprint() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("GCash", "GCash", "Wallet", listening = true, finance = true))
            db.ledgerDao().saveAccount(Account(1, "GCash", AccountType.WALLET, linkedApps = setOf("GCash")))
            val body = "PHP 800.00 added to your wallet from ACME CORP."
            val key = "same-key"
            val update = 1_900_000_000_000L
            val legacy = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$key\u0000$body".toByteArray(Charsets.UTF_8))
                .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            val captures = CaptureRepositoryImpl(db.rawCaptureDao(), database = db)
            captures.record(RawCapture(sourceApp = "GCash", capturedAt = Clock.System.now(), body = body,
                result = CaptureResult.NEEDS_REVIEW, reason = "legacy", fingerprint = legacy))
            db.rawCaptureDao().clearLog()

            val source = source(db, update)
            source.capture(event(key, "GCash", body, update - 1))
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
            assertTrue(db.transactionDao().all().isEmpty())

            source.capture(event(key, "GCash", body, update + 1))
            source.capture(event(key, "GCash", body, update + 1))
            assertEquals(1, db.rawCaptureDao().observeLog(null).first().size)
            assertEquals(1, db.transactionDao().all().size)
        } finally { db.close() }
    }

    @Test fun replayedNotificationsKeepTheirOwnTimeAndBadTimesFallBackToNow() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("GCash", "GCash", "Wallet", listening = true, finance = true))
            db.ledgerDao().saveAccount(Account(1, "GCash", AccountType.WALLET, linkedApps = setOf("GCash")))
            val source = source(db)
            val before = Clock.System.now()
            val old = before - 3.days
            val body = "PHP 800.00 added to your wallet from ACME CORP."
            source.capture(event("old", "GCash", body, old.toEpochMilliseconds()))
            source.capture(event("future", "GCash", "$body Ref 2", (before + 2.hours).toEpochMilliseconds()))
            source.capture(event("missing", "GCash", "$body Ref 3", 0))
            val after = Clock.System.now()

            val occurred = (db.transactionDao().all().map { it.occurredAtMillis } + db.ledgerDao().drafts().map { it.occurredAtMillis }).sorted()
            assertEquals(3, occurred.size)
            assertEquals(old.toEpochMilliseconds(), occurred[0])
            // A future or missing posted time can't be trusted; capture time stands in for it.
            occurred.drop(1).forEach { assertTrue(it in before.toEpochMilliseconds()..after.toEpochMilliseconds(), "$it") }
            // Captured-at stays the processing time, even for the replayed one.
            assertTrue(db.rawCaptureDao().observeLog(null).first().all { it.capturedAtMillis >= before.toEpochMilliseconds() })
        } finally { db.close() }
    }

    @Test fun billDatesWithoutAYearResolveAgainstThePostedDate() = runTest {
        val db = database()
        try {
            db.allowedAppDao().upsert(AllowedAppEntity("Globe", "Globe", "Telco", listening = true, finance = true))
            // Posted 40 days ago and replayed now. Measured from today, a yearless date 35 days back would roll to next
            // year; measured from the posted date it is the date the notice meant.
            val zone = TimeZone.currentSystemDefault()
            val postedOn = (Clock.System.now() - 40.days).toLocalDateTime(zone).date
            val dueOn = postedOn.plus(5, DateTimeUnit.DAY)
            source(db).capture(event("replay", "Globe", "Your Globe Postpaid bill of PHP 1,499.00 is due on ${dueOn.month.name} ${dueOn.day}.",
                postedOn.atStartOfDayIn(zone).toEpochMilliseconds()))
            assertEquals(dueOn.toEpochDays(), db.billDao().observeBills().first().single().startsOnDay)
        } finally { db.close() }
    }

    @Test fun postedTimePolicy() {
        val now = kotlin.time.Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds())
        fun at(posted: Long) = NotificationEvent("k", "a", posted) { NotificationContent("", "") }.occurredAt(now)
        assertEquals(now - 1.days, at((now - 1.days).toEpochMilliseconds()))
        assertEquals(now, at(0))
        assertEquals(now, at(-5))
        assertEquals(now, at((now + 1.hours).toEpochMilliseconds()))
        // Inside the clock-skew allowance a slightly early reading is capped, never later than now.
        assertEquals(now, at((now + kotlin.time.Duration.parse("2m")).toEpochMilliseconds()))
    }
}
