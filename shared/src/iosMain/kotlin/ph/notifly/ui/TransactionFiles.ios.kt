package ph.notifly.ui

import androidx.compose.runtime.Composable
import ph.notifly.data.transfer.ReportPdfRows

@Composable
actual fun rememberTransactionFiles(
    onImport: suspend (String) -> Unit,
    onImportReport: suspend (ReportPdfRows) -> Unit,
    exportCsv: suspend () -> String,
    onMessage: suspend (String) -> Unit,
): TransactionFiles = TransactionFiles(available = false)
