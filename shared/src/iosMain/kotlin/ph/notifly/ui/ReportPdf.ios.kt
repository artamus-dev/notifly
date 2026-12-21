package ph.notifly.ui

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberReportPdfSaver(pages: () -> List<ReportPage>, onMessage: suspend (String) -> Unit): ReportPdfSaver =
    ReportPdfSaver(available = false)
