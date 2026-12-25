package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.parser.NotificationIdentifiers
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
class CapturePersistenceTest {
    @Test fun appMappingCategorizesNewCapturesButFinanceAndManualEditsStayUnchanged() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            db.ledgerDao().seedCategories()
            val food = db.ledgerDao().categories().first { it.name == "Food" }
            db.allowedAppDao().upsert(AllowedAppEntity("test.food", "[TEST] Food", "Other", true, categoryId = food.id))
            val captures = CaptureRepositoryImpl(db.rawCaptureDao(), database = db)
            val transactions = ph.notifly.data.repository.TransactionRepositoryImpl(db.transactionDao())
            val now = Clock.System.now()
            val capture = RawCapture(sourceApp = "[TEST] Food", capturedAt = now, body = null, result = CaptureResult.PARSED,
                reason = "Parsed", fingerprint = "mapped")
            val tx = Transaction(title = "[TEST] Order", amountMinor = 1250, type = TransactionType.EXPENSE,
                status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = now,
                sourceApp = "test.food", captureId = null, accountId = 1)
            captures.recordParsed(capture, tx)
            val mapped = transactions.observeAll().first().single()
            assertEquals("Food", mapped.category)
            assertEquals(food.id, mapped.categoryId)
            assertEquals(TransactionStatus.NEEDS_REVIEW, mapped.status)
            transactions.upsert(mapped.copy(category = "Other", categoryId = null))
            assertEquals("Other", transactions.byId(mapped.id)?.category)
            db.allowedAppDao().setFinance("test.food", true)
            captures.recordParsed(capture.copy(fingerprint = "finance"), tx.copy(title = "[TEST] Finance"))
            assertEquals("Other", transactions.observeAll().first().first { it.title == "[TEST] Finance" }.category)
        } finally { db.close() }
    }

    @Test fun nullableIdentifiersRoundTripAcrossDraftsTransfersAndRetention() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repository = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val first = NotificationIdentifier(IdentifierType.REFERENCE, "001/AbC-123")
            val second = NotificationIdentifier(IdentifierType.TRANSACTION, "TX-456")
            val (capture, tx) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "identifier-out")
            repository.recordParsed(capture.copy(identifiers = listOf(first)), tx.copy(identifiers = listOf(first)))
            val (incoming, inTx) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "identifier-in")
            // Distinct leg references still merge; an identical reference now requires explicit duplicate resolution.
            repository.recordParsed(incoming.copy(identifiers = listOf(second)), inTx.copy(identifiers = listOf(second)))
            assertEquals(listOf(first, second), db.transactionDao().observeAll().first().single().toDomain().identifiers)
            val draft = CapturedDraft(title = "[TEST] unknown account", amountMinor = 10000,
                type = TransactionType.EXPENSE, inbound = false, occurredAt = now, sourceApp = "com.test",
                identifiers = listOf(second))
            repository.recordDraft(capture.copy(fingerprint = "identifier-draft", identifiers = listOf(second)), draft)
            assertEquals(draft.identifiers, db.ledgerDao().drafts().single().toDomain().identifiers)
            assertNull(repository.observeLog().first().first().body)
            assertEquals(listOf(second), repository.observeLog().first().single { it.fingerprint == "identifier-draft" }.identifiers)
            repository.clearLog()
            assertEquals(listOf(first, second), db.transactionDao().observeAll().first().single().toDomain().identifiers)
            assertEquals(listOf(second), db.ledgerDao().drafts().single().toDomain().identifiers)
            val storedDraft = db.ledgerDao().drafts().single()
            val savedId = db.ledgerDao().confirmDraft(storedDraft.id, Transaction(title = draft.title,
                amountMinor = draft.amountMinor, type = draft.type, status = TransactionStatus.CONFIRMED,
                category = "Other", occurredAt = now, sourceApp = draft.sourceApp, captureId = null, accountId = 1).toEntity())
            assertEquals(listOf(second), db.transactionDao().byId(savedId)!!.toDomain().identifiers)
            assertTrue(db.ledgerDao().drafts().isEmpty())
            assertNull(decodeIdentifiers(null))
            assertNull(encodeIdentifiers(emptyList()))
            assertEquals(listOf(first), decodeIdentifiers(encodeIdentifiers(listOf(first, first))))
            assertNull(decodeIdentifiers("FUTURE\tnew-value"))
        } finally { db.close() }
    }

    @Test fun legacyIgnoredCapturesRemainVisibleAndClearable() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            db.rawCaptureDao().record(RawCapture(sourceApp = "wallet", capturedAt = Clock.System.now(),
                body = "legacy text", result = CaptureResult.IGNORED, reason = "Ignored").toEntity())
            val row = captures.observeLog().first().single()
            assertEquals(CaptureResult.IGNORED, row.result)
            assertNull(row.body)
            assertEquals(listOf(row), captures.observeLog(CaptureResult.IGNORED).first())
            assertTrue(captures.observeLog(CaptureResult.PARSED).first().isEmpty())
            captures.clearLog()
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
        } finally { db.close() }
    }

    @Test fun retentionKeepsOrdinaryTextButNeverPasscodeText() = runTest {
        val file = java.io.File.createTempFile("retain-secret", ".preferences_pb").also { it.delete() }
        val storeJob = kotlinx.coroutines.SupervisorJob()
        val storeScope = kotlinx.coroutines.CoroutineScope(storeJob + kotlinx.coroutines.Dispatchers.IO)
        val preferences = AppPreferences(androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = storeScope) { file })
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            preferences.setKeepRawText(true)
            val repository = CaptureRepositoryImpl(db.rawCaptureDao(), preferences = preferences, database = db)
            val now = Clock.System.now()
            fun capture(id: String, body: String) = RawCapture(sourceApp = "wallet", capturedAt = now, body = body,
                extras = mapOf("text" to body), result = CaptureResult.UNRECOGNIZED, reason = "Not recognized", fingerprint = id,
                identifiers = NotificationIdentifiers.extract(body))
            val secret = "[TEST] Ref: ABC789. One-time passcode: 123456."
            repository.record(capture("plain", "[TEST] Order shipped"))
            repository.record(capture("record", secret))
            repository.recordDraft(capture("draft", secret), CapturedDraft(title = "[TEST] Shop", amountMinor = 100,
                type = TransactionType.EXPENSE, inbound = false, occurredAt = now, sourceApp = "wallet", accountId = 1))
            repository.recordBill(capture("bill", secret), Bill(name = "[TEST] Bill", amountMinor = 100,
                startsOn = kotlinx.datetime.LocalDate(2026, 12, 1), repeat = BillRepeat.ONCE,
                status = TransactionStatus.NEEDS_REVIEW, detected = true, createdAt = now))
            repository.recordParsed(capture("parsed", secret), Transaction(title = "[TEST] Parsed", amountMinor = 200,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
                occurredAt = now, sourceApp = "wallet", captureId = null, accountId = 1))

            val stored = db.rawCaptureDao().observeLog(null).first().map { it.toDomain() }.associateBy { it.fingerprint }
            assertEquals(setOf("plain", "record", "draft", "bill", "parsed"), stored.keys)
            assertEquals("[TEST] Order shipped", stored.getValue("plain").body)
            (stored - "plain").values.forEach {
                assertNull(it.body, it.fingerprint)
                assertTrue(it.extras.isEmpty(), it.fingerprint)
                assertNull(it.identifiers, it.fingerprint)
            }
            assertEquals(2, db.transactionDao().all().size + db.ledgerDao().drafts().size)
            assertEquals(1, db.billDao().observeBills().first().size)
        } finally { db.close(); storeJob.cancel(); storeJob.join(); file.delete() }
    }

    @Test fun revokingRetentionHidesAndErasesBodiesAndPreventsNewRetention() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = java.io.File.createTempFile("retain", ".preferences_pb").also { it.delete() }
        val storeJob = kotlinx.coroutines.SupervisorJob()
        val storeScope = kotlinx.coroutines.CoroutineScope(storeJob + kotlinx.coroutines.Dispatchers.IO)
        val preferences = AppPreferences(androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = storeScope) { file })
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repository = CaptureRepositoryImpl(db.rawCaptureDao(), preferences = preferences)
            val capture = RawCapture(sourceApp = "wallet", capturedAt = Clock.System.now(), body = "private",
                extras = mapOf("android.title" to "private"), result = CaptureResult.UNRECOGNIZED, reason = "Not recognized")
            suspend fun stored() = db.rawCaptureDao().observeLog(null).first().map { it.toDomain() }
            preferences.setKeepRawText(true)
            repository.record(capture)
            assertEquals("private", stored().single().body)
            preferences.setKeepRawText(false)
            assertNull(repository.observeLog().first().single().body)
            repository.redactBodies()
            repository.record(capture)
            assertEquals(2, stored().size)
            assertTrue(stored().all { it.body == null && it.extras.isEmpty() })
        } finally { db.close(); storeJob.cancel(); storeJob.join(); file.delete() }
    }
    @Test fun duplicateDeliveryIsAtomicAndAlwaysNeedsReview() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val capture = RawCapture(sourceApp = "wallet", capturedAt = Clock.System.now(), body = "private text",
                result = CaptureResult.PARSED, reason = "Parsed", fingerprint = "same-notification-and-content")
            val transaction = Transaction(title = "Merchant", amountMinor = 1250, type = TransactionType.EXPENSE,
                status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Clock.System.now(), sourceApp = "wallet", captureId = null, accountId = 1)
            val id = captures.recordParsed(capture, transaction)
            assertTrue(id > 0)
            assertEquals(-1L, captures.recordParsed(capture, transaction))
            assertEquals(1, db.transactionDao().observeAll().first().size)
            assertEquals(id, db.transactionDao().observeAll().first().single().captureId)
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
            assertNull(captures.observeLog().first().single().body)
            assertFailsWith<IllegalArgumentException> {
                captures.recordParsed(capture.copy(fingerprint = "new"), transaction.copy(status = TransactionStatus.CONFIRMED))
            }
            assertEquals(1, captures.observeLog().first().size)
            captures.clearLog()
            assertEquals(-1L, captures.recordParsed(capture, transaction))
            assertEquals(1, db.transactionDao().observeAll().first().size)
            db.transactionDao().delete(db.transactionDao().observeAll().first().single().id)
            assertEquals(-1L, captures.recordParsed(capture, transaction))
            assertEquals(0, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }

    private fun leg(app: String, pkg: String, type: TransactionType, amountMinor: Long, occurredAt: kotlin.time.Instant, fingerprint: String) =
        RawCapture(sourceApp = app, capturedAt = occurredAt, body = "body", result = CaptureResult.PARSED, reason = "Parsed", fingerprint = fingerprint) to
            Transaction(title = "Payment", amountMinor = amountMinor, type = type, status = TransactionStatus.NEEDS_REVIEW,
                category = "Other", occurredAt = occurredAt, sourceApp = pkg, captureId = null, accountId = if (pkg == "com.maya") 1 else 2)

    private suspend fun transferDb(vararg finance: String = arrayOf("com.maya", "com.maribank")): AppDatabase {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        finance.forEach { db.allowedAppDao().upsert(AllowedAppEntity(it, it, "Bank", listening = true, finance = true)) }
        return db
    }

    @Test fun importsCanRepeatOnlyOnceNothingUsesThem() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            fun draft(account: Long?, app: String = "com.maya") = CapturedDraft(title = "[TEST] receipt", amountMinor = 50_000,
                type = TransactionType.EXPENSE, inbound = false, occurredAt = now, sourceApp = app, accountId = account)
            fun capture(id: String) = RawCapture(sourceApp = "[TEST]", capturedAt = now, body = null,
                result = CaptureResult.NEEDS_REVIEW, reason = "[TEST]", fingerprint = id)
            suspend fun reimport(id: String, draft: CapturedDraft): Boolean {
                captures.releaseUnusedReceipt(id)
                return captures.recordDraft(capture(id), draft) != -1L
            }

            captures.record(capture("unread"))
            assertTrue(reimport("unread", draft(null)), "an unrecognized import can be read again")
            assertFalse(reimport("unread", draft(null)), "its draft is still waiting")
            db.ledgerDao().deleteDraft(db.ledgerDao().drafts().single().id)
            assertTrue(reimport("unread", draft(1)))
            assertFalse(reimport("unread", draft(1)), "its transaction still exists")
            db.transactionDao().deleteLocally(db.transactionDao().all().single().id)
            assertTrue(reimport("unread", draft(1)))
            assertEquals(4, captures.observeLog().first().size, "every attempt stays in the log")

            // The second leg merges into the first one's transfer, which keeps only the first capture's ID.
            val second = draft(2, "com.maribank").copy(type = TransactionType.INCOME, inbound = true)
            assertTrue(captures.recordDraft(capture("merged"), second) > 0)
            val transfer = db.transactionDao().all().single()
            assertEquals("TRANSFER", transfer.type)
            db.transactionDao().saveLocally(transfer.copy(amountMinor = 60_000))
            assertFalse(reimport("merged", second), "an edited transfer still uses the merged receipt")
            db.transactionDao().deleteLocally(transfer.id)

            // Here the waiting draft is the side whose capture ID is lost.
            val waiting = draft(1).copy(type = TransactionType.TRANSFER)
            assertTrue(captures.recordDraft(capture("waiting"), waiting) > 0)
            assertEquals(1, db.ledgerDao().drafts().size)
            assertTrue(captures.recordDraft(capture("arriving"), second) > 0)
            assertEquals("TRANSFER", db.transactionDao().all().single().type)
            assertFalse(reimport("waiting", waiting))
            assertFalse(reimport("arriving", second))
            db.transactionDao().deleteLocally(db.transactionDao().all().single().id)

            captures.clearLog()
            assertFalse(reimport("arriving", second), "without a log entry its use is unknown")
        } finally { db.close() }
    }

    @Test fun transferPairMergesIntoOneConfirmedRow() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (outCapture, outTx) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "leg-out")
            val (inCapture, inTx) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "leg-in")
            captures.recordParsed(outCapture, outTx)
            captures.recordParsed(inCapture, inTx)
            val rows = db.transactionDao().observeAll().first()
            assertEquals(1, rows.size)
            assertEquals("TRANSFER", rows.single().type)
            assertEquals("CONFIRMED", rows.single().status)
            assertEquals(rows.single().id, db.transactionDao().pendingChanges().single().transactionId)
            assertEquals("Maya → MariBank", rows.single().title)
            assertEquals("com.maya" to "com.maribank", rows.single().fromApp to rows.single().toApp)
            assertEquals(2, captures.observeLog().first().size)
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
        } finally { db.close() }
    }

    @Test fun unresolvedDuplicateGroupNeverPairsWithAnUnrelatedTransferLeg() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao(), database = db)
            val now = Clock.System.now()
            val x = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST/X"))
            val y = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST/Y"))
            val (aCapture, aTx) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "dup-a")
            captures.recordParsed(aCapture.copy(identifiers = x), aTx.copy(identifiers = x))
            captures.recordParsed(aCapture.copy(fingerprint = "dup-b", identifiers = x), aTx.copy(title = "[TEST] B", identifiers = x))
            val queue = db.transactionDao().pendingChanges()
            val (cCapture, cTx) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "dup-c")
            assertTrue(captures.recordParsed(cCapture.copy(identifiers = y), cTx.copy(identifiers = y)) > 0)
            val rows = db.transactionDao().observeAll().first().map { it.toDomain() }
            assertEquals(3, rows.size)
            assertEquals(TransactionStatus.NEEDS_REVIEW, rows.single { it.title == "Payment" && it.type == TransactionType.EXPENSE }.status)
            assertEquals(TransactionStatus.DUPLICATE, rows.single { it.title == "[TEST] B" }.status)
            val c = rows.single { it.type == TransactionType.INCOME }
            assertEquals(TransactionStatus.NEEDS_REVIEW, c.status)
            assertEquals(y, c.identifiers)
            assertEquals(3, captures.observeLog().first().size)
            assertEquals(queue, db.transactionDao().pendingChanges())
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
        } finally { db.close() }
    }

    @Test fun mergedTransferKeepsOutboundFeeInEitherArrivalOrder() = runTest {
        for (outboundFirst in listOf(true, false)) {
            val db = transferDb()
            try {
                db.seedTestAccounts()
                val captures = CaptureRepositoryImpl(db.rawCaptureDao())
                val at = Clock.System.now()
                suspend fun add(inbound: Boolean, key: String) {
                    val accountId = if (inbound) 2L else 1L
                    captures.recordDraft(
                        RawCapture(sourceApp = "Bank", capturedAt = at, body = null, result = CaptureResult.NEEDS_REVIEW,
                            reason = "Parsed", fingerprint = key),
                        CapturedDraft(title = "Transfer", amountMinor = 50000, type = TransactionType.TRANSFER,
                            inbound = inbound, occurredAt = at, sourceApp = if (inbound) "com.maribank" else "com.maya",
                            accountId = accountId, feeMinor = if (inbound) 0 else 250),
                    )
                }
                if (outboundFirst) { add(false, "out-first"); add(true, "in-second") }
                else { add(true, "in-first"); add(false, "out-second") }
                assertEquals(250L, db.transactionDao().observeAll().first().single().feeMinor)
            } finally { db.close() }
        }
    }
    @Test fun capturedTransferWithBothEndsIsStoredConfirmed() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val at = Clock.System.now()
            val capture = RawCapture(sourceApp = "Maya", capturedAt = at, body = null, result = CaptureResult.NEEDS_REVIEW, reason = "Parsed", fingerprint = "both-ends")
            captures.recordDraft(capture, CapturedDraft(title = "Transfer", amountMinor = 50000, type = TransactionType.TRANSFER,
                inbound = false, occurredAt = at, sourceApp = "com.maya", accountId = 1, toAccountId = 2))
            val row = db.transactionDao().observeAll().first().single()
            assertEquals("TRANSFER", row.type)
            assertEquals("CONFIRMED", row.status)
            assertEquals(row.id, db.transactionDao().pendingChanges().single().transactionId)
        } finally { db.close() }
    }
    @Test fun mergedTransferIsNotMatchedAgain() = runTest {
        val db = transferDb("com.maya", "com.maribank", "com.gcash")
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            listOf(
                leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "third-1"),
                leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "third-2"),
                leg("GCash", "com.gcash", TransactionType.INCOME, 50000, now + 60.seconds, "third-3"),
            ).forEach { (c, t) -> captures.recordParsed(c, t) }
            val rows = db.transactionDao().observeAll().first()
            assertEquals(2, rows.size)
            assertEquals(1, rows.count { it.title == "Maya → MariBank" })
        } finally { db.close() }
    }
    @Test fun flaggedTransferLegKeepsItsDirection() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("MariBank", "com.maribank", TransactionType.EXPENSE, 50000, now, "flagged-1")
            val (c2, t2) = leg("Maya", "com.maya", TransactionType.TRANSFER, 50000, now + 30.seconds, "flagged-2")
            captures.recordParsed(c1, t1)
            captures.recordParsed(c2, t2.copy(fromApp = "com.maya"))
            // A transfer leg with no destination waits as a draft until its counterpart arrives.
            assertEquals(1, db.transactionDao().observeAll().first().size)
            assertEquals(1, db.ledgerDao().drafts().size)
            val (c3, t3) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 45.seconds, "flagged-3")
            captures.recordParsed(c3, t3)
            assertEquals("Maya → MariBank", db.transactionDao().observeAll().first().single { it.type == "TRANSFER" }.title)
        } finally { db.close() }
    }
    @Test fun sameDirectionDoesNotMerge() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "same-dir-1")
            val (c2, t2) = leg("MariBank", "com.maribank", TransactionType.EXPENSE, 50000, now + 30.seconds, "same-dir-2")
            captures.recordParsed(c1, t1)
            captures.recordParsed(c2, t2)
            assertEquals(2, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }
    @Test fun outsideWindowDoesNotMerge() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "window-1")
            val (c2, t2) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 3.minutes, "window-2")
            captures.recordParsed(c1, t1)
            captures.recordParsed(c2, t2)
            assertEquals(2, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }
    @Test fun sameAppDoesNotMerge() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "same-app-1")
            val (c2, t2) = leg("Maya", "com.maya", TransactionType.INCOME, 50000, now + 30.seconds, "same-app-2")
            captures.recordParsed(c1, t1)
            captures.recordParsed(c2, t2)
            assertEquals(2, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }
    @Test fun sameAppAcrossDifferentAccountsDoesNotMerge() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "multi-out")
            val (c2, t2) = leg("Maya", "com.maya", TransactionType.INCOME, 50000, now + 30.seconds, "multi-in")
            captures.recordParsed(c1, t1)
            captures.recordParsed(c2, t2.copy(accountId = 2))
            val rows = db.transactionDao().observeAll().first()
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.status == "NEEDS_REVIEW" })
        } finally { db.close() }
    }

    @Test fun confirmedCandidateDoesNotMerge() = runTest {
        val db = transferDb()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "confirmed-1")
            captures.recordParsed(c1, t1)
            val stored = db.transactionDao().observeAll().first().single()
            db.transactionDao().upsert(stored.copy(status = "CONFIRMED"))
            val (c2, t2) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "confirmed-2")
            captures.recordParsed(c2, t2)
            assertEquals(2, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }
    @Test fun nonFinanceAppDoesNotMerge() = runTest {
        val db = transferDb("com.maya")
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val now = Clock.System.now()
            val (c1, t1) = leg("Maya", "com.maya", TransactionType.EXPENSE, 50000, now, "non-finance-1")
            val (c2, t2) = leg("MariBank", "com.maribank", TransactionType.INCOME, 50000, now + 30.seconds, "non-finance-2")
            // Only finance apps can be linked to an account, so a non-finance capture arrives without one.
            captures.recordParsed(c1, t1.copy(accountId = 0))
            captures.recordParsed(c2, t2)
            assertTrue(db.transactionDao().observeAll().first().none { it.type == "TRANSFER" })
            assertEquals(1, db.ledgerDao().drafts().size)
        } finally { db.close() }
    }
}
