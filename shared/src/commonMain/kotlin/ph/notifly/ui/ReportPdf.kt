package ph.notifly.ui

import androidx.compose.runtime.Composable

/** [save] opens the system file picker, asks for the PIN, then writes the PDF; unsupported platforms report [available] false. */
internal class ReportPdfSaver(val available: Boolean, val busy: Boolean = false, val save: (filename: String) -> Unit = {})

/** [pages] is read after the PIN check, so the file matches what is on screen then. */
@Composable
internal expect fun rememberReportPdfSaver(pages: () -> List<ReportPage>, onMessage: suspend (String) -> Unit): ReportPdfSaver
