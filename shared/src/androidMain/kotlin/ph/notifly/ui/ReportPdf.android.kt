package ph.notifly.ui

import android.content.ContentResolver
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

/** Paints [pages] with the platform PDF writer. Text is cut with an ellipsis where an op gives a width. */
internal fun writeReportPdf(pages: List<ReportPage>, out: OutputStream) {
    val document = PdfDocument()
    try {
        val plain = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
        val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        val rule = Paint().apply { color = android.graphics.Color.GRAY; strokeWidth = 0.5f }
        pages.forEachIndexed { index, page ->
            val sheet = document.startPage(PdfDocument.PageInfo.Builder(REPORT_PAGE_WIDTH, REPORT_PAGE_HEIGHT, index + 1).create())
            page.ops.forEach { op ->
                when (op) {
                    is ReportOp.Rule -> sheet.canvas.drawLine(op.x1, op.y, op.x2, op.y, rule)
                    is ReportOp.Text -> {
                        val paint = (if (op.bold) bold else plain).apply {
                            textSize = op.size
                            color = if (op.muted) android.graphics.Color.DKGRAY else android.graphics.Color.BLACK
                            textAlign = if (op.align == ReportAlign.RIGHT) Paint.Align.RIGHT else Paint.Align.LEFT
                        }
                        sheet.canvas.drawText(op.maxWidth?.let { paint.ellipsized(op.text, it) } ?: op.text, op.x, op.y, paint)
                    }
                }
            }
            document.finishPage(sheet)
        }
        document.writeTo(out)
    } finally { document.close() }
}

private fun Paint.ellipsized(text: String, width: Float): String {
    val fits = breakText(text, true, width, null)
    if (fits >= text.length) return text
    var keep = breakText(text, true, width - measureText("…"), null).coerceAtMost(text.length)
    // Never split a surrogate pair.
    if (keep > 0 && Character.isHighSurrogate(text[keep - 1])) keep--
    return text.take(keep).trimEnd() + "…"
}

@Composable
internal actual fun rememberReportPdfSaver(pages: () -> List<ReportPage>, onMessage: suspend (String) -> Unit): ReportPdfSaver {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val currentPages by rememberUpdatedState(pages)
    val message by rememberUpdatedState(onMessage)
    var busy by remember { mutableStateOf(false) }
    // The picker has already created an empty document; declining the PIN check removes it again.
    var chosen by remember { mutableStateOf<Uri?>(null) }
    val authorize = rememberSensitiveAction { chosen?.let(resolver::discard); chosen = null; busy = false }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) busy = false
        else { chosen = uri; authorize { scope.launch {
            chosen = null
            busy = true
            try {
                val report = currentPages()
                withContext(Dispatchers.IO) { checkNotNull(resolver.openOutputStream(uri, "wt")).buffered().use { writeReportPdf(report, it) } }
                message("Report saved as a readable PDF. Keep the file private.")
            } catch (e: CancellationException) { resolver.discard(uri); throw e }
            catch (_: Exception) { resolver.discard(uri); message("Couldn't save the report. Export again to retry.") }
            finally { busy = false }
        } } }
    }
    return ReportPdfSaver(available = true, busy = busy) { filename ->
        busy = true
        try { picker.launch(filename) }
        catch (_: Exception) { busy = false; scope.launch { message("No file picker is available on this device.") } }
    }
}

/** A failed save must not leave a half-written PDF that looks like a report. */
private fun ContentResolver.discard(uri: Uri) {
    try { DocumentsContract.deleteDocument(this, uri) } catch (_: Exception) {}
}
