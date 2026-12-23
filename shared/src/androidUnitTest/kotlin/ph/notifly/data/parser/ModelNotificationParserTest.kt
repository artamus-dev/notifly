package ph.notifly.data.parser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.diagnostics.TransactionMetrics
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AllowedAppEntity
import ph.notifly.data.repository.AllowListRepositoryImpl
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.domain.source.NotificationContent
import ph.notifly.domain.source.NotificationEvent
import ph.notifly.domain.source.NotificationTransactionSource
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class ModelNotificationParserTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val classifier by lazy {
        NotificationClassifier(context.assets.open(MODEL_ASSET).bufferedReader().use { it.readText() })
    }
    private val parser = ModelNotificationParser(context, NotificationParser())
    private val hasModel = MODEL_ASSET in context.assets.list("").orEmpty()

    // Builds without the private model (forks, Dependabot) still run every rules-only check.
    private fun requireModel() = assumeTrue("$MODEL_ASSET not bundled", hasModel)

    @Test fun feedbackRegressionDataPassesBothRulesAndBundledModel() {
        val cases = JSONArray(javaClass.getResource("/notifications.regression.json")!!.readText())
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val id = case.getString("id")
            val body = case.getString("text")
            for (actual in listOf(NotificationParser().parse(body), parser.parse(case.getString("source"), body))) {
                if (case.isNull("type")) {
                    assertIs<ParseOutcome.Unrecognized>(actual, id)
                } else {
                    val draft = assertIs<ParseOutcome.Parsed>(actual, id).draft
                    assertEquals(case.getString("type"), draft.type.name.lowercase(), id)
                    assertEquals(case.getLong("amount_minor"), draft.amountMinor, id)
                    if (case.optBoolean("review")) assertTrue(draft.needsReview, id)
                    if (case.has("amount_high")) assertEquals(case.getBoolean("amount_high"), draft.amountConfidence == Confidence.HIGH, id)
                }
            }
        }
    }

    @Test fun bundledModelPredictsRegressionDirections() {
        requireModel()
        val cases = JSONArray(javaClass.getResource("/notifications.regression.json")!!.readText())
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            if (!case.has("model_direction")) continue
            val prediction = classifier.classify(case.getString("source"), case.getString("text"))
            assertEquals(case.getString("model_direction"), prediction.direction, case.getString("id"))
            if (case.optBoolean("model_confident"))
                assertTrue(prediction.confidence >= classifier.minConfidence, case.getString("id"))
        }
    }

    @Test fun distancePenaltyDecreasesAsWordsAndLinesIncrease() {
        var previous = 1.1
        for (distance in 0..9) {
            val context = AmountContexts.select("Paid " + "word ".repeat(distance) + "PHP100")!!
            assertEquals(distance, context.cue!!.distance)
            assertTrue(context.factor <= previous)
            previous = context.factor
        }
        assertEquals(0.5, AmountContexts.select("Paid " + "word ".repeat(10) + "PHP100")!!.factor)
        assertEquals(0.0, AmountContexts.select("Your current balance is PHP400K.")!!.factor)
        for (lines in 0..2) assertEquals(1 - .08 * lines,
            AmountContexts.select("Paid" + "\n".repeat(lines) + " PHP100")!!.factor, 1e-12)
    }

    @Test fun bundledClassifierMatchesPythonAndIgnoresChangingNumbers() {
        requireModel()
        val original = classifier.classify("GCash", "You received PHP 1200.00 from Juan. Ref 1234.")
        val changed = classifier.classify("GCash", "You received PHP 98765.43 from Juan. Ref 998877.")
        assertEquals(original, changed)
        assertEquals("income", original.direction)
        assertEquals(null, original.label) // Direction alone never proves account ownership.
        assertEquals("unknown_ownership", original.reason)
        // Reference values from classifier.py using the 2026-10-20 asset pinned in tools/fetch_model.sh.
        assertEquals(0.9817053326772661, original.confidence, 1e-9)
        assertEquals(0.008324625198359473, original.probabilities.getValue("expense"), 1e-9)
        assertEquals(0.009970042124374245, original.probabilities.getValue("other"), 1e-9)
        assertTrue(classifier.demoOnly)
    }

    @Test fun classifierAddsDirectionWhereRulesHaveNoVerbAndExtractsRawAmount() {
        requireModel()
        val result = assertIs<ParseOutcome.Parsed>(parser.parse(
            "GCash", "PHP 800.00 added to your wallet from ACME CORP.",
        ))
        assertEquals(TransactionType.INCOME, result.draft.type)
        assertEquals(80_000L, result.draft.amountMinor)
        assertEquals("ACME CORP", result.draft.merchant)
        assertEquals(true, result.draft.inbound)
        assertTrue(result.draft.matchedDirection.startsWith("On-device model"))
        val changed = assertIs<ParseOutcome.Parsed>(parser.parse(
            "GCash", "PHP 98765.43 added to your wallet from ACME CORP.",
        ))
        assertEquals(9_876_543L, changed.draft.amountMinor)
    }

    @Test fun otherNotificationsAreUnrecognizedAndUncertainRulesNeedReview() {
        assertIs<ParseOutcome.Unrecognized>(parser.parse("Messages", "Your OTP is 123456. Do not share it."))
        assertIs<ParseOutcome.Unrecognized>(parser.parse("ShopBack", "Save PHP 500.00 today. Shop now and get cashback."))
        assertIs<ParseOutcome.Unrecognized>(parser.parse("GCash", "Payment of PHP 100.00 to SHOP failed."))
        assertIs<ParseOutcome.Unrecognized>(parser.parse("GCash", "x".repeat(4097)))
        assertIs<ParseOutcome.Unrecognized>(parser.parse("GCash", ""))
        val uncertain = assertIs<ParseOutcome.Parsed>(parser.parse("Grab", "Paid one two three four PHP569 to GRAB."))
        assertEquals(56_900L, uncertain.draft.amountMinor)
        assertEquals(Confidence.LOW, uncertain.draft.directionConfidence)
        assertTrue(uncertain.draft.needsReview)
        assertTrue(uncertain.reason.contains("Model confidence is low"))
    }

    @Test fun missingModelFallsBackToRulesAndNeedsReview() {
        val rulesOnly = ModelNotificationParser(context, NotificationParser(), asset = "absent_model.json")
        val result = assertIs<ParseOutcome.Parsed>(rulesOnly.parse("Grab", "Paid one two three four PHP569 to GRAB."))
        assertEquals(56_900L, result.draft.amountMinor)
        assertEquals(Confidence.LOW, result.draft.directionConfidence)
        assertTrue(result.draft.needsReview)
        assertTrue(result.reason.contains("Model confidence is low"))
        assertIs<ParseOutcome.Unrecognized>(rulesOnly.parse("Messages", "Your OTP is 123456. Do not share it."))
    }

    @Test fun likelySelfTransfersStillNeedOwnershipReview() {
        val result = assertIs<ParseOutcome.Parsed>(parser.parse(
            "GCash", "You received PHP 1200.00 from Juan. Ref 1234.", listOf("Juan Bank"),
        ))
        assertEquals(TransactionType.TRANSFER, result.draft.type)
        assertEquals(true, result.draft.inbound)
        assertTrue(result.draft.needsReview)
    }

    @Test fun captureUsesModelOnlyForAllowedAppsAndKeepsLedgerInReview() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
        try {
            // Missing installed packages exercise the normal package-name source fallback.
            db.allowedAppDao().upsert(AllowedAppEntity("GCash", "GCash", "Wallet", listening = true, finance = true))
            val ledger = ph.notifly.data.repository.LedgerRepositoryImpl(db.ledgerDao(), ph.notifly.data.local.appPreferences(context))
            val metricRecords = mutableListOf<Pair<TransactionMetricEvent, Triple<String?, TransactionType?, TransactionMetricReason>>>()
            val metrics = object : TransactionMetrics {
                override fun record(event: TransactionMetricEvent, sourceApp: String?, direction: TransactionType?, reason: TransactionMetricReason) {
                    metricRecords += event to Triple(sourceApp, direction, reason)
                }
            }
            ledger.saveAccount(ph.notifly.domain.model.Account(1, "GCash", ph.notifly.domain.model.AccountType.WALLET, linkedApps = setOf("GCash")))
            val source = NotificationTransactionSource(context, CaptureRepositoryImpl(db.rawCaptureDao()),
                AllowListRepositoryImpl(db.allowedAppDao()), parser, ledger,
                ph.notifly.data.parser.BillReminderParser(), ph.notifly.data.parser.CardStatementParser(),
                ph.notifly.data.repository.TransactionRepositoryImpl(db.transactionDao()), metrics)
            source.capture(NotificationEvent("blocked", "blocked.app", 0) { error("Blocked app content must not be read") })
            assertTrue(db.rawCaptureDao().observeLog(null).first().isEmpty())
            val body = "PHP 800.00 added to your wallet from ACME CORP."
            val event = NotificationEvent("model-income", "GCash", 0) { NotificationContent("", body) }
            source.capture(event)
            source.capture(event)
            val row = db.transactionDao().observeAll().first().single()
            assertEquals("INCOME", row.type)
            assertEquals("NEEDS_REVIEW", row.status)
            assertEquals(80_000L, row.amountMinor)
            assertEquals(0L, db.transactionDao().observeConfirmedNetMinor().first())
            assertEquals(listOf(TransactionMetricEvent.PARSED, TransactionMetricEvent.NEEDS_REVIEW), metricRecords.map { it.first })
            assertTrue(metricRecords.all { it.second.first == "GCash" && it.second.second == TransactionType.INCOME })
            assertNull(db.rawCaptureDao().observeLog(null).first().single().body)
            source.capture(NotificationEvent("otp", "GCash", 0) {
                NotificationContent("", "Your OTP is 123456. Do not share it. Reference: SECRET001.")
            })
            assertEquals(1, db.transactionDao().observeAll().first().size)
            assertTrue(db.rawCaptureDao().observeLog(null).first().any { it.result == "UNRECOGNIZED" })
            assertTrue(db.rawCaptureDao().observeLog(null).first().all { it.identifiers == null })
            source.capture(NotificationEvent("order-only", "GCash", 0) {
                NotificationContent("", "Your order #000123 has shipped.")
            })
            val order = db.rawCaptureDao().observeLog(null).first().single { it.identifiers != null }
            assertEquals("UNRECOGNIZED", order.result)
            assertNull(order.body)
            assertTrue(order.identifiers!!.contains("000123"))
            assertEquals(1, db.transactionDao().observeAll().first().size)
        } finally { db.close() }
    }
}
