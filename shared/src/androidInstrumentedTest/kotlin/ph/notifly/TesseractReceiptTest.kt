package ph.notifly

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.data.parser.ReceiptParser
import ph.notifly.data.share.OcrModels
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.TesseractTextRecognizer
import ph.notifly.domain.source.parseShared

/**
 * Synthetic [TEST] receipts drawn onto bitmaps, read back through Tesseract and the real row/parse
 * path. Only the light case is asserted; the other styles report their parse rate and time to the
 * instrumentation status, which lands in the test report rather than logcat.
 */
@RunWith(AndroidJUnit4::class)
class TesseractReceiptTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val parser = ModelNotificationParser(context, NotificationParser())

    private val receipts = listOf(
        "BPI" to "[TEST] Transfer successful\nAmount PHP 150.00\nFrom account ending 1234\nRef No. TEST000001",
        "GCash" to "[TEST] Express Send\nSent PHP 150.00 to [TEST] Merchant\nRef No. TEST000002",
        "Maya" to "[TEST] You paid PHP 150.00 to [TEST] Merchant\nRef No. TEST000003",
        "MariBank" to "[TEST] Transfer complete\nAmount PHP 150.00\nRef No. TEST000004",
        "" to "[TEST] Fund transfer\nAmount PHP 150.00\nReference No. TEST000005",
    )

    private class Style(val name: String, val background: Int, val foreground: Int, val textSize: Float, val banner: Int? = null)

    private val styles = listOf(
        Style("light", Color.WHITE, Color.BLACK, 56f),
        Style("dark", Color.BLACK, Color.WHITE, 56f),
        Style("banner", Color.WHITE, Color.BLACK, 56f, banner = Color.rgb(0, 90, 200)),
        Style("small", Color.WHITE, Color.BLACK, 24f),
    )

    private fun draw(style: Style, text: String): Bitmap {
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(style.background)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = style.textSize; color = style.foreground }
        var y = 220f
        if (style.banner != null) {
            canvas.drawRect(0f, 0f, 1080f, 360f, Paint().apply { color = style.banner })
            paint.color = Color.WHITE
            y = 200f
        }
        for ((index, line) in text.lines().withIndex()) {
            if (style.banner != null && index == 2) paint.color = style.foreground
            if (style.banner != null && index == 2) y = 480f
            canvas.drawText(line, 60f, y, paint)
            y += style.textSize * 2.2f
        }
        return bitmap
    }

    private fun runAll(models: OcrModels, assertLight: Boolean, tag: String) {
        val recognizer = TesseractTextRecognizer(models)
        val report = Bundle()
        for (style in styles) {
            var parsed = 0
            var elapsed = 0L
            var lightFailures = 0
            for ((label, text) in receipts) {
                val bitmap = draw(style, text)
                val start = SystemClock.elapsedRealtime()
                val rows = try { runBlocking { recognizer.recognize(bitmap) } } finally { bitmap.recycle() }
                elapsed += SystemClock.elapsedRealtime() - start
                val outcome = parseShared(ReceiptParser(), parser, label, OcrRows.toText(rows), emptyList())
                if (outcome is ParseOutcome.Parsed && outcome.draft.amountMinor == 15_000L) parsed++ else lightFailures++
            }
            report.putString("$tag.${style.name}", "parsed $parsed/${receipts.size}, ${elapsed / receipts.size} ms each")
            if (assertLight && style.name == "light") assertTrue("light receipts parsed $parsed/${receipts.size}", lightFailures == 0)
        }
        instrumentation.sendStatus(0, report)
    }

    @Test fun bundledFastModel() = runAll(OcrModels(context), assertLight = true, tag = "fast")

    @Test fun downloadedAccurateModel() {
        val models = OcrModels(context)
        val downloaded = runBlocking { models.download { } }
        assumeTrue("accurate model not downloadable here", downloaded)
        try {
            assertTrue(models.hasBest())
            runAll(models, assertLight = true, tag = "best")
        } finally {
            runBlocking { models.delete() }
        }
    }
}
