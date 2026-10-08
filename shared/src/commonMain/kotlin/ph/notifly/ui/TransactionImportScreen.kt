package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space

@Composable
internal fun TransactionImportScreen(model: TransactionImportModel, demo: Boolean, onReview: () -> Unit) {
    val accounts by model.accounts.collectAsState(emptyList())
    val activeAccounts = remember(accounts) { accounts.filterNot { it.archived }.sortedBy { it.name.lowercase() } }
    val groups = remember(model.entries) {
        model.entries.flatMap { entry ->
            listOf(entry to false) + if (entry.transaction.type == TransactionType.TRANSFER) listOf(entry to true) else emptyList()
        }.groupBy { (entry, destination) -> importAccountKey(entry, destination) }
            .entries.sortedBy { (key, _) -> (key.name ?: key.sourceApp ?: "Manual / unassigned").lowercase() }
    }
    val assignments = remember(groups, model.mapping, activeAccounts) {
        groups.associate { (key, endpoints) ->
            val (entry, destination) = endpoints.first()
            key to (model.mapping[key]?.takeIf { id -> activeAccounts.any { it.id == id } }
                ?: suggestedImportAccount(entry, destination, activeAccounts))
        }
    }
    val valid = remember(model.entries, assignments) {
        model.entries.isNotEmpty() && model.entries.all { entry ->
            val from = assignments[importAccountKey(entry, false)]
            val to = assignments[importAccountKey(entry, true)]
            from != null && (entry.transaction.type != TransactionType.TRANSFER || (to != null && from != to))
        }
    }
    val files = rememberTransactionFiles(onImport = model::readCsv, exportCsv = { "" }, onMessage = model::fileError)
    val canChoose = files.available && !files.busy && !model.saving && !demo
    val total = model.entries.size
    Column(Modifier.fillMaxSize().imePadding()) {
        // Progress stays in view while the list scrolls and counts skipped duplicates too.
        if (model.saving || model.importedCount != null) Column(
            Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(if (model.saving) "Importing transactions" else "Import complete", style = MaterialTheme.typography.titleMedium)
            Text("${model.processedRows} / $total rows processed", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { if (total == 0) 0f else model.processedRows.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            if (model.saving && model.processedRows == total) Text("Finishing import…")
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            if (total == 0) item {
                Text("Bring your transactions into Notifly", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(Space.sm))
                Text("Choose a Notifly or Budge CSV. Assign each account once, then import its transactions for review.")
            }
            item {
                if (demo) Text("Switch off demo mode to import your transactions.")
                else if (!files.available) Text("File import is available on Android.")
                else if (files.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Reading CSV…") }
                else if (!model.saving) OutlinedButton(onClick = files.import, enabled = canChoose, modifier = Modifier.fillMaxWidth()) {
                    Text(if (total == 0 || model.importedCount != null) "Choose CSV file" else "Choose a different CSV")
                }
            }
            model.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            val imported = model.importedCount
            if (imported != null) item {
                Text("$imported transactions imported for review. ${total - imported} duplicates skipped.", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(Space.sm))
                Text("Imported transactions need your review before they count toward your balance.")
            }
            else if (total > 0 && !model.saving) {
                item {
                    Text("Assign accounts", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(Space.sm))
                    Text("$total transactions · ${assignments.count { it.value != null }} / ${groups.size} accounts assigned")
                    Spacer(Modifier.height(Space.sm))
                    Text("Named accounts share one choice across all rows. Unnamed transfer destinations are assigned separately. Exact duplicates are skipped; missing categories are added.")
                    if (activeAccounts.isEmpty()) Text("Create an account in Settings → Accounts first.", color = MaterialTheme.colorScheme.error)
                }
                items(groups) { (key, endpoints) ->
                    val (entry, destination) = endpoints.first()
                    val name = (if (destination) entry.toAccountName else entry.accountName)
                        ?: key.sourceApp ?: "Manual / unassigned"
                    val roles = endpoints.map { (row, to) -> if (to) "To" else if (row.transaction.type == TransactionType.TRANSFER) "From" else "Account" }.distinct()
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text("${endpoints.size} account uses · ${roles.joinToString(" / ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val label = listOfNotNull(name, key.type?.name?.lowercase()).joinToString(" · ")
                        AccountPicker(if (key.destination == null) label else "${if (key.destination) "To" else "Account"}: $label", assignments[key], activeAccounts) { model.assign(key, it) }
                    }
                }
                if (!valid) item { Text("Choose all accounts. From and To must differ for each transfer.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (total > 0 && !model.saving) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Button(onClick = { if (model.importedCount != null) onReview() else model.import(assignments) },
                enabled = model.importedCount != null || (valid && !files.busy && !demo),
                modifier = Modifier.fillMaxWidth().padding(Space.lg)) {
                Text(if (model.importedCount != null) "Review transactions" else "Import $total transactions")
            }
        }
    }
}
