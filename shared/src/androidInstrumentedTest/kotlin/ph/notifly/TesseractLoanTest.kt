package ph.notifly

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.parser.LoanParser
import ph.notifly.data.share.OcrModels
import ph.notifly.data.share.OcrRows
import ph.notifly.data.share.TesseractTextRecognizer
import org.junit.Assert.assertEquals

@RunWith(AndroidJUnit4::class)
class TesseractLoanTest {
    @Test fun syntheticLoanUsesTheProductionOcrAndParser() = runBlocking {
        val bitmap = Bitmap.createBitmap(1080, 2000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 44f }
        val text = """
            [TEST] Loan Details
            Total loan amount PHP 1,200.00
            Start Date 24 Aug 2030
            Loan Tenure 3 months
            Admin Fee PHP 0.00
            Monthly Repayment Details
            1/3, PHP 414.00 Paid
            Due Date: 24 Sep 2030
            2/3, PHP 414.00 Unpaid
            Due Date: 24 Oct 2030
            3/3, PHP 413.99 Unpaid
            Due Date: 24 Nov 2030
        """.trimIndent()
        text.lines().forEachIndexed { index, line -> canvas.drawText(line, 40f, 120f + index * 100f, paint) }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rows = try { TesseractTextRecognizer(OcrModels(context)).recognize(bitmap) } finally { bitmap.recycle() }
        val loan = requireNotNull(LoanParser().parse(OcrRows.toText(rows), "Shopee"))
        assertEquals(120_000L, loan.principalMinor)
        assertEquals(124_199L, loan.scheduleTotalMinor)
        assertEquals(41_400L, loan.previouslyPaidMinor)
        assertEquals(3, loan.paymentCount)
    }
}
