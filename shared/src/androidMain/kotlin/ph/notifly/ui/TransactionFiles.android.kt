package ph.notifly.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ph.notifly.data.transfer.PdfText
import ph.notifly.data.transfer.PdfUnsupported
import ph.notifly.data.transfer.ReportPdfImport
import ph.notifly.data.transfer.ReportPdfRows
import ph.notifly.data.transfer.TransactionCsv
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.nio.charset.CodingErrorAction
import kotlin.time.Clock

@Composable
actual fun rememberTransactionFiles(
    onImport: suspend (String) -> Unit,
    onImportReport: suspend (ReportPdfRows) -> Unit,
    exportCsv: suspend () -> String,
    onMessage: suspend (String) -> Unit,
): TransactionFiles {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val currentImport by rememberUpdatedState(onImport)
    val currentReport by rememberUpdatedState(onImportReport)
    val currentExport by rememberUpdatedState(exportCsv)
    val message by rememberUpdatedState(onMessage)
    var busy by remember { mutableStateOf(false) }
    val authorize = rememberSensitiveAction { busy = false }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) busy = false
        if (uri != null) scope.launch {
            busy = true
            try {
                val read = withContext(Dispatchers.IO) { readPicked(checkNotNull(resolver.openInputStream(uri))) }
                when (read) {
                    is Picked.Csv -> currentImport(read.text)
                    is Picked.Report -> currentReport(read.rows)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: PdfUnsupported) { message(e.message ?: "Couldn't read this PDF.") }
            catch (_: Exception) { message("Couldn't read this file. Check that it is a UTF-8 Notifly or Budge transaction export under 5 million characters.") }
            finally { busy = false }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) busy = false
        if (uri != null) authorize { scope.launch {
            busy = true
            try {
                val csv = currentExport()
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write(csv) }
                }
                message("Transactions exported as readable CSV. Keep the file private.")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("Couldn't export transactions. The file may be incomplete; export again to retry.") }
            finally { busy = false }
        } }
    }
    return TransactionFiles(available = true, busy = busy,
        import = {
            busy = true
            try { importer.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/pdf", "application/octet-stream")) }
            catch (_: Exception) { busy = false; scope.launch { message("No file picker is available on this device.") } }
        },
        export = {
            busy = true
            try { exporter.launch("notifly_transactions_${Clock.System.now().epochSeconds}.csv") }
            catch (_: Exception) { busy = false; scope.launch { message("No file picker is available on this device.") } }
        })
}

private sealed interface Picked {
    class Csv(val text: String) : Picked
    class Report(val rows: ReportPdfRows) : Picked
}

/** A file starting `%PDF-` is read as a Notifly report; anything else as the UTF-8 CSV it always was. PDF bytes live only in memory here. */
private fun readPicked(raw: InputStream): Picked = raw.buffered().use { input ->
    input.mark(8)
    val head = ByteArray(5).let { it.copyOf(input.read(it).coerceAtLeast(0)) }
    input.reset()
    if (head.decodeToString() == "%PDF-") {
        val bytes = ByteArrayOutputStream().also { out ->
            val buffer = ByteArray(16_384)
            while (out.size() <= PdfText.MAX_BYTES) { val count = input.read(buffer); if (count < 0) break; out.write(buffer, 0, count) }
        }.toByteArray()
        Picked.Report(ReportPdfImport.read(PdfText.pages(bytes, ::inflateCapped)))
    } else InputStreamReader(input, Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)).let { reader ->
        val result = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            require(result.length + count <= TransactionCsv.MAX_CHARS) { "CSV is too large. Use a file under 5 million characters." }
            result.append(buffer, 0, count)
        }
        Picked.Csv(result.toString())
    }
}

private const val MAX_INFLATED = 40_000_000

/** Flate decompression that stops at [MAX_INFLATED] bytes, so a small crafted file can't exhaust memory. */
internal fun inflateCapped(data: ByteArray): ByteArray {
    val inflater = Inflater()
    try {
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (!inflater.finished()) {
            val count = try { inflater.inflate(buffer) } catch (_: DataFormatException) { throw PdfUnsupported("This PDF could not be read.") }
            if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buffer, 0, count)
            if (out.size() > MAX_INFLATED) throw PdfUnsupported("This PDF has too much text.")
        }
        return out.toByteArray()
    } finally { inflater.end() }
}
