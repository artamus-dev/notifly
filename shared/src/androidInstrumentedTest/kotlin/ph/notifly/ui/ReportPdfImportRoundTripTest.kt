package ph.notifly.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.transfer.PdfText
import ph.notifly.data.transfer.ReportPdfImport
import ph.notifly.domain.model.TransactionType
import java.io.ByteArrayOutputStream

/** The PDF Android's own writer produces is the only layout import supports, so read it back exactly as the picker does. */
@RunWith(AndroidJUnit4::class)
class ReportPdfImportRoundTripTest {
    @Test fun importReadsBackWhatTheReportWrites() {
        val rows = (1..90).map { ReportRow(LocalDate(2026, 12, 1 + it % 28), "[TEST] Item $it", "Food", "[TEST] Wallet", it * 137L, if (it % 9 == 0) ReportRowKind.INCOME else ReportRowKind.EXPENSE) } +
            ReportRow(LocalDate(2026, 12, 30), "[TEST] Move", "Transfer", "[TEST] Wallet → [TEST] Bank", 5_000, ReportRowKind.TRANSFER)
        val report = MonthlyReport(LocalDate(2026, 12, 1), LocalDate(2026, 12, 31), false, true, emptyList(), 0, 0, 0, 0, 0, 0, 0,
            emptyList(), emptyList(), emptyList(), rows, rows.size, 0)
        val pages = layoutReport(report, ReportSections(), LocalDate(2027, 1, 2))
        assertTrue(pages.size > 1)
        val pdf = ByteArrayOutputStream().also { writeReportPdf(pages, it) }.toByteArray()

        val read = ReportPdfImport.read(PdfText.pages(pdf, ::inflateCapped), TimeZone.UTC)

        assertEquals(1, read.problems.size)
        assertEquals(90, read.entries.size)
        read.entries.forEachIndexed { i, entry ->
            assertEquals("[TEST] Item ${i + 1}", entry.transaction.title)
            assertEquals((i + 1) * 137L, entry.transaction.amountMinor)
            assertEquals(if ((i + 1) % 9 == 0) TransactionType.INCOME else TransactionType.EXPENSE, entry.transaction.type)
            assertEquals("[TEST] Wallet", entry.accountName)
        }
    }
}
