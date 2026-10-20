package ph.notifly

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.parser.LoanParser
import ph.notifly.data.share.OcrModels
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.TesseractTextRecognizer
import ph.notifly.domain.model.LoanDraft
import ph.notifly.data.share.paidPaymentDrafts
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Opt-in local references: images/expectations stay outside Git and are removed by the caller. */
@RunWith(AndroidJUnit4::class)
class LoanReferenceOcrTest {
    @Test fun privateReferenceImages() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val enabled = InstrumentationRegistry.getArguments().getString("loanReferences") == "true"
        assumeTrue("Supply private reference files and -e loanReferences true", enabled)
        val context = instrumentation.targetContext
        val directory = File(context.getExternalFilesDir(null), "loan-reference")
        val models = OcrModels(context)
        val accurate = InstrumentationRegistry.getArguments().getString("accurate") == "true"
        if (accurate) assertTrue("Accurate model downloaded", models.download { })
        else assertTrue("Bundled model selected", !models.hasBest())
        try {
            val recognizer = TesseractTextRecognizer(models)
            val allFailures = mutableListOf<String>()
            for (name in listOf("SLoan", "GLoan")) {
                val expected = JSONObject(File(directory, "$name.json").readText())
                val bitmap = requireNotNull(BitmapFactory.decodeFile(File(directory, "$name.jpg").path))
                val text = try { OcrRows.toText(recognizer.recognize(bitmap)) } finally { bitmap.recycle() }
                val draft = LoanParser().parse(text, if (name == "SLoan") "Shopee" else "GCash")
                val values = draft?.values().orEmpty()
                val failed = expected.keys().asSequence().filter { key ->
                    val target = expected.opt(key).takeUnless { it == JSONObject.NULL }?.toString()
                    target != values[key]
                }.toList()
                val report = Bundle().apply {
                    putString("loan.$name", "${if (accurate) "accurate preference, bundled loan pass" else "bundled loan pass"}: checked ${expected.length()} fields; mismatches: ${failed.joinToString()}")
                    // Labels only: no raw OCR, amounts, dates, account or reference identifiers leave memory.
                    putString("loan.$name.labels", listOf("Total loan amount", "Start Date", "Admin Fee", "Total Processing Fee", "Principal Amount", "Total Amount Due", "Amount Paid", "Loan Due on")
                        .filter { text.contains(it, true) }.joinToString())
                }
                instrumentation.sendStatus(0, report)
                if (draft == null) allFailures += "$name unrecognized"
                if (failed.isNotEmpty()) allFailures += "$name: ${failed.joinToString()}"
            }
            assertTrue(allFailures.joinToString("; "), allFailures.isEmpty())
        } finally {
            if (accurate) models.delete()
        }
    }

    private fun LoanDraft.values(): Map<String, String?> = buildMap {
        put("name", name)
        put("lender", lender)
        put("principalMinor", principalMinor?.toString())
        put("paymentPrincipalMinor", paymentPrincipalMinor?.toString())
        put("totalPayableMinor", totalPayableMinor?.toString())
        put("scheduleTotalMinor", scheduleTotalMinor?.toString())
        put("paidMinor", previouslyPaidMinor?.toString())
        put("monthlyPaymentMinor", monthlyPaymentMinor?.toString())
        put("paymentCount", paymentCount?.toString())
        put("startedOn", startedOn?.toString())
        put("nextDueOn", nextDueOn?.toString())
        put("interestMinor", interestMinor?.toString())
        put("feeMinor", feeMinor?.toString())
        fees.forEach { (key, value) -> put("fee.$key", value.toString()) }
        rates.forEach { (key, value) -> put("rate.$key", value) }
        val candidates = paidPaymentDrafts(Instant.parse("2030-01-01T12:00:00Z"), TimeZone.UTC)
        put("paidDraft.count", candidates.size.toString())
        candidates.forEachIndexed { index, candidate ->
            put("paidDraft.$index.amountMinor", candidate.draft.amountMinor.toString())
            put("paidDraft.$index.type", candidate.draft.type.name)
            put("paidDraft.$index.summary", (candidate.key == "paid-summary").toString())
            put("paidDraft.$index.accountUnknown", (candidate.draft.accountId == null).toString())
            put("paidDraft.$index.inboundUnknown", (candidate.draft.inbound == null).toString())
            put("paidDraft.$index.dateWarning", candidate.reason.contains("before confirming").toString())
            put("paidDraft.$index.date", candidate.draft.occurredAt.toLocalDateTime(TimeZone.UTC).date.toString())
        }
        payments.forEach { payment ->
            put("payment.${payment.number}.amountMinor", payment.amountMinor.toString())
            put("payment.${payment.number}.dueOn", payment.dueOn?.toString())
            put("payment.${payment.number}.paid", payment.paid?.toString())
        }
    }
}
