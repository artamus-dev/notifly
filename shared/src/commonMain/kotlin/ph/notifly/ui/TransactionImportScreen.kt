package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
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
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
    val wide = directive.maxHorizontalPartitions > 1 && total > 0 && !model.saving && model.importedCount == null
    val summary: LazyListScope.() -> Unit = {
        if (wide) item {
            Text("${transactionCount(total)}", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.sm))
            Text("Import for review. Nothing counts toward your balance until you confirm it, except transfers between your accounts.")
        }
        // The row count includes skipped duplicates.
        if (model.saving || model.importedCount != null) item { Column(
            Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(if (model.saving) "Importing transactions" else "Import complete", style = MaterialTheme.typography.titleMedium)
            Text("${model.processedRows} / $total rows processed", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { if (total == 0) 0f else model.processedRows.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            if (model.saving && model.processedRows == total) Text("Finishing import…")
        } }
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
            Text("${transactionCount(imported)} imported for review. ${total - imported} ${if (total - imported == 1) "duplicate" else "duplicates"} skipped.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Space.sm))
            Text("Imported transactions need your review before they count toward your balance, except transfers between your accounts.")
        }
        else if (total > 0 && !model.saving && wide) item {
            Text("Exact duplicates are skipped. Missing categories are added.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val mappings: LazyListScope.() -> Unit = {
        if (total > 0 && !model.saving && model.importedCount == null) {
            item {
                Text("Assign accounts", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.sm))
                Text("${transactionCount(total)} · ${assignments.count { it.value != null }} / ${groups.size} accounts assigned")
                Spacer(Modifier.height(Space.sm))
                Text("Choose once for each account in your file.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    if (key.destination == true) Text("This unnamed transfer destination is assigned separately.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!valid) item { Text("Choose all accounts. From and To must differ for each transfer.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (!wide) item { Text("Exact duplicates are skipped. Missing categories are added.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    val actionLabel = if (model.importedCount != null) "Review transactions" else "Import ${transactionCount(total)}"
    val enabled = model.importedCount != null || (valid && !files.busy && !demo)
    val act = { if (model.importedCount != null) onReview() else model.import(assignments) }
    val form: @Composable () -> Unit = {
        val content: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier, contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                if (!wide) summary()
                mappings()
            }
        }
        if (total > 0 && !model.saving) StickyActionScaffold(actions = {
            Button(onClick = act, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(actionLabel)
            }
        }, topBarAction = { TextButton(onClick = act, enabled = enabled) { Text(actionLabel) } }, content = content)
        else content(Modifier.fillMaxSize().imePadding())
    }
    if (wide) ListDetailPaneScaffold(directive,
        calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(), null),
        listPane = { AnimatedPane {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.lg), content = summary)
        } }, detailPane = { AnimatedPane { form() } })
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 600.dp).fillMaxSize()) { form() }
    }
}
