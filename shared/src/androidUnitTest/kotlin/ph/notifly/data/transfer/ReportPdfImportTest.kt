package ph.notifly.data.transfer

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*
import ph.notifly.ui.*
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.test.*

class ReportPdfImportTest {
    private val zone = TimeZone.UTC

    private fun row(day: Int, title: String, category: String, account: String, minor: Long, kind: ReportRowKind) =
        ReportRow(LocalDate(2026, 12, day), title, category, account, minor, kind)

    private fun report(rows: List<ReportRow>) = MonthlyReport(
        start = LocalDate(2026, 12, 1), end = LocalDate(2026, 12, 31), inProgress = false, allAccounts = true, accountNames = emptyList(),
        income = 0, spent = 0, adjustments = 0, transfersWithin = 0, transfersOut = 0, transfersIn = 0, transferFees = 0,
        incomeCategories = emptyList(), expenseCategories = emptyList(), accountLines = emptyList(), rows = rows, rowCount = rows.size, unconfirmed = 0)

    /** Writes [pages] the way Android's PDF writer does: a Type 3 font with a ToUnicode map, single-byte glyph codes, the page flipped by one matrix and one `Td` per glyph. */
    private fun pdf(pages: List<ReportPage>, compress: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = HashMap<Int, Int>()
        fun obj(id: Int, body: ByteArray) { offsets[id] = out.size(); out.write("$id 0 obj\n".toByteArray()); out.write(body); out.write("\nendobj\n".toByteArray()) }
        fun text(s: String) = s.toByteArray(Charsets.ISO_8859_1)
        fun stream(dict: String, data: ByteArray, flate: Boolean): ByteArray {
            val bytes = if (flate) Deflater().let { d -> d.setInput(data); d.finish(); ByteArrayOutputStream().also { o -> val b = ByteArray(4096); while (!d.finished()) o.write(b, 0, d.deflate(b)) }.toByteArray() } else data
            return text("<< $dict${if (flate) " /Filter /FlateDecode" else ""} /Length ${bytes.size} >>\nstream\n") + bytes + text("\nendstream")
        }
        out.write(text("%PDF-1.4\n"))
        val pageIds = pages.indices.map { 10 + it * 2 }
        obj(1, text("<< /Type /Catalog /Pages 2 0 R >>"))
        obj(2, text("<< /Type /Pages /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>"))
        val codes = pages.flatMap { p -> p.ops.filterIsInstance<ReportOp.Text>().flatMap { it.text.toList() } }.distinct().withIndex().associate { it.value to it.index + 1 }
        check(codes.size < 256)
        obj(3, text("<< /Type /Font /Subtype /Type3 /FontMatrix [.0005 0 0 -.0005 0 0] /FirstChar 0 /LastChar 255 /ToUnicode 4 0 R >>"))
        obj(4, stream("", text("/CIDInit /ProcSet findresource begin 12 dict begin begincmap 1 begincodespacerange <00> <FF> endcodespacerange\n${codes.size} beginbfchar\n" +
            codes.entries.joinToString("\n") { (c, code) -> "<%02X> <%04X>".format(code, c.code) } + "\nendbfchar\nendcmap"), compress))
        pages.forEachIndexed { i, page ->
            val content = buildString {
                append("1 0 0 -1 0 842 cm\n")
                page.ops.filterIsInstance<ReportOp.Text>().forEach { op ->
                    val x = if (op.align == ReportAlign.RIGHT) op.x - op.text.length * 5f else op.x
                    append("BT\n/F0 ${op.size} Tf\n1 0 0 -1 0 0 Tm\n$x ${-op.y} Td ")
                    op.text.forEachIndexed { i, c -> append("${if (i == 0) 0 else 5} 0 Td <%02X> Tj\n".format(codes.getValue(c))) }
                    append("ET\n")
                }
            }
            obj(pageIds[i], text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F0 3 0 R >> >> /Contents ${pageIds[i] + 1} 0 R >>"))
            obj(pageIds[i] + 1, stream("", text(content), compress))
        }
        out.write(text("trailer\n<< /Root 1 0 R /Size 99 >>\n%%EOF\n"))
        return out.toByteArray()
    }

    private fun import(report: MonthlyReport, compress: Boolean = true) =
        ReportPdfImport.read(PdfText.pages(pdf(layoutReport(report, ReportSections(), LocalDate(2027, 1, 2)), compress), ::inflate), zone)

    private fun inflate(data: ByteArray): ByteArray = inflateCapped(data)

    @Test fun readsExpensesAndIncomeAsExactReviewDrafts() {
        val read = import(report(listOf(
            row(3, "Coffee", "Food", "Wallet", 15_029, ReportRowKind.EXPENSE),
            row(5, "Salary", "Income", "BDO", 1_234_567_805, ReportRowKind.INCOME))))
        assertTrue(read.problems.isEmpty(), read.problems.toString())
        val (coffee, salary) = read.entries
        assertEquals(15_029L, coffee.transaction.amountMinor); assertEquals(TransactionType.EXPENSE, coffee.transaction.type)
        assertEquals("Wallet", coffee.accountName); assertNull(coffee.accountType); assertEquals("Food", coffee.transaction.category)
        assertEquals(1_234_567_805L, salary.transaction.amountMinor); assertEquals(TransactionType.INCOME, salary.transaction.type)
        assertEquals(LocalDate(2026, 12, 3).atStartOfDayIn(zone), coffee.transaction.occurredAt)
        read.entries.forEach {
            assertEquals(TransactionStatus.NEEDS_REVIEW, it.transaction.status)
            assertNull(it.transaction.identifiers); assertNull(it.transaction.captureId); assertEquals("PHP", it.transaction.currency)
        }
    }

    @Test fun readsLigatureGlyphsAsTheirLetters() {
        val pages = layoutReport(report(listOf(row(1, "Office", "Food", "Wallet", 100, ReportRowKind.EXPENSE))), ReportSections(), LocalDate(2027, 1, 2)).map { page ->
            ReportPage(page.ops.map { if (it is ReportOp.Text) it.copy(text = it.text.replace("ffi", "\uFB03").replace("fl", "\uFB02").replace("fi", "\uFB01")) else it })
        }
        assertEquals("Office", ReportPdfImport.read(PdfText.pages(pdf(pages, true), ::inflate), zone).entries.single().transaction.title)
    }

    @Test fun plainAndCompressedStreamsReadTheSame() {
        val rows = listOf(row(1, "Rent", "Home", "BDO", 5_000_000, ReportRowKind.EXPENSE))
        assertEquals(import(report(rows), compress = false).entries, import(report(rows), compress = true).entries)
    }

    @Test fun readsNonPesoCurrenciesAtTheirOwnScale() {
        val usd = ReportRow(LocalDate(2026, 12, 2), "Hotel", "Travel", "Visa", 124_050, ReportRowKind.EXPENSE)
        // The report writes the row amount with the peso format today; a USD row is built by hand to prove the scale handling.
        val pages = layoutReport(report(listOf(usd)), ReportSections(), LocalDate(2027, 1, 2)).map { page ->
            ReportPage(page.ops.map { if (it is ReportOp.Text && it.text == money(-124_050)) it.copy(text = money(-124_050, "USD")) else it })
        }
        val read = ReportPdfImport.read(PdfText.pages(pdf(pages, true), ::inflate), zone)
        assertEquals("USD", read.entries.single().transaction.currency)
        assertEquals(124_050L, read.entries.single().transaction.amountMinor)
    }

    @Test fun leavesOutTransfersFeesAndCutOffTextAndSaysSo() {
        val read = import(report(listOf(
            row(2, "Move", "Transfer", "BDO → Wallet", 100_000, ReportRowKind.TRANSFER),
            row(2, "Transfer fee · Move", "Transfer fees", "BDO", 1_500, ReportRowKind.EXPENSE),
            row(4, "A very long merchant name the report cut…", "Food", "Wallet", 2_000, ReportRowKind.EXPENSE),
            row(6, "Lunch", "Food", "Wallet", 25_000, ReportRowKind.EXPENSE))))
        assertEquals(listOf("Lunch"), read.entries.map { it.transaction.title })
        assertEquals(3, read.problems.size)
        assertTrue(read.problems.none { it.contains("100") || it.contains("Move") }, "problems must not echo cell contents")
    }

    @Test fun readsReportsThatSpanPages() {
        val rows = (1..120).map { row(1 + it % 28, "Item $it", "Food", "Wallet", it * 100L, ReportRowKind.EXPENSE) }
        val pages = layoutReport(report(rows), ReportSections(), LocalDate(2027, 1, 2))
        assertTrue(pages.size > 1)
        val read = ReportPdfImport.read(PdfText.pages(pdf(pages, true), ::inflate), zone)
        assertEquals(120, read.entries.size)
        assertEquals((1..120).map { it * 100L }, read.entries.map { it.transaction.amountMinor })
    }

    @Test fun rejectsAReportWithoutTheTransactionTable() {
        val pages = layoutReport(report(listOf(row(1, "Rent", "Home", "BDO", 100, ReportRowKind.EXPENSE))), ReportSections(transactions = false), LocalDate(2027, 1, 2))
        assertFailsWith<PdfUnsupported> { ReportPdfImport.read(PdfText.pages(pdf(pages, true), ::inflate), zone) }
    }

    @Test fun rejectsEditedOrForeignLayouts() {
        val pages = layoutReport(report(listOf(row(1, "Rent", "Home", "BDO", 100, ReportRowKind.EXPENSE))), ReportSections(), LocalDate(2027, 1, 2))
        fun read(p: List<ReportPage>) = ReportPdfImport.read(PdfText.pages(pdf(p, true), ::inflate), zone)
        // A different title, a missing footer and a page marker that disagrees with the page count are each enough to refuse the file.
        assertFailsWith<PdfUnsupported> { read(pages.map { p -> ReportPage(p.ops.map { if (it is ReportOp.Text && it.text == "Monthly report") it.copy(text = "Statement of account") else it }) }) }
        assertFailsWith<PdfUnsupported> { read(pages.map { p -> ReportPage(p.ops.filterNot { it is ReportOp.Text && it.text.startsWith("Notifly monthly report") }) }) }
        assertFailsWith<PdfUnsupported> { read(pages.map { p -> ReportPage(p.ops.map { if (it is ReportOp.Text && it.text.startsWith("Page ")) it.copy(text = "Page 1 of 9") else it }) }) }
    }

    @Test fun rejectsFilesThatAreNotPlainPdfs() {
        assertFailsWith<PdfUnsupported> { PdfText.pages("not a pdf".toByteArray(), ::inflate) }
        assertFailsWith<PdfUnsupported> { PdfText.pages("%PDF-1.4\n1 0 obj << /Encrypt 2 0 R >> endobj\ntrailer << /Root 1 0 R >>".toByteArray(), ::inflate) }
        assertFailsWith<PdfUnsupported> { PdfText.pages(ByteArray(PdfText.MAX_BYTES + 1), ::inflate) }
    }

    @Test fun refusesFilesBuiltToExhaustTheStackOrTheClock() {
        val nested = "%PDF-1.4\n1 0 obj ${"[".repeat(100_000)} endobj\ntrailer << /Root 1 0 R >>"
        assertFailsWith<PdfUnsupported> { PdfText.pages(nested.toByteArray(), ::inflate) }
        val loop = "%PDF-1.4\n1 0 obj << /Pages 2 0 R >> endobj\n2 0 obj << /Kids [${"2 0 R ".repeat(500)}] >> endobj\ntrailer << /Root 1 0 R >>"
        assertFailsWith<PdfUnsupported> { PdfText.pages(loop.toByteArray(), ::inflate) }
    }

    @Test fun refusesStreamsThatNameThemselvesOrRepeatInContents() {
        fun file(contents: String, stream: String) = ("%PDF-1.4\n1 0 obj << /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] >> endobj\n" +
            "3 0 obj << /Type /Page /MediaBox [0 0 595 842] /Contents $contents /Resources << >> >> endobj\n$stream\ntrailer << /Root 1 0 R >>").toByteArray()
        assertFailsWith<PdfUnsupported> { PdfText.pages(file("4 0 R", "4 0 obj << /Filter 4 0 R /Length 0 >>\nstream\n\nendstream endobj"), ::inflate) }
        assertFailsWith<PdfUnsupported> { PdfText.pages(file("[${"4 0 R ".repeat(50)}]", "4 0 obj << /Length 0 >>\nstream\n\nendstream endobj"), ::inflate) }
    }

    @Test fun reportsATableTheReportItselfCutShort() {
        val short = report(listOf(row(1, "Rent", "Home", "BDO", 100, ReportRowKind.EXPENSE))).copy(rowCount = 5_400)
        val read = ReportPdfImport.read(PdfText.pages(pdf(layoutReport(short, ReportSections(), LocalDate(2027, 1, 2)), true), ::inflate), zone)
        assertEquals(1, read.entries.size)
        assertEquals(listOf("The report lists only its first 1 of 5400 rows. The rest can't be imported."), read.notes)
        assertTrue(read.problems.isEmpty())
    }

    @Test fun refusesAFlateStreamThatInflatesPastTheCap() {
        val bomb = Deflater().let { d -> d.setInput(ByteArray(50_000_000)); d.finish(); ByteArrayOutputStream().also { o -> val b = ByteArray(65_536); while (!d.finished()) o.write(b, 0, d.deflate(b)) }.toByteArray() }
        assertFailsWith<PdfUnsupported> { inflateCapped(bomb) }
        assertFailsWith<PdfUnsupported> { inflateCapped(byteArrayOf(1, 2, 3, 4)) }
    }
}
