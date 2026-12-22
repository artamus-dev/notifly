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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    val scope = rememberCoroutineScope()
    val files = rememberTransactionFiles(onImport = model::readCsv, onImportReport = model::readReport, exportCsv = { "" }, onMessage = model::fileError)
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
            Text("Choose a Notifly, Budge or bank CSV, or a monthly report PDF saved from Notifly. Assign each account once, then import its transactions for review.")
        }
        item {
            if (demo) Text("Switch off demo mode to import your transactions.")
            else if (!files.available) Text("File import is available on Android.")
            else if (files.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Reading file…") }
            else if (!model.saving) OutlinedButton(onClick = files.import, enabled = canChoose, modifier = Modifier.fillMaxWidth()) {
                Text(if (total == 0 || model.importedCount != null) "Choose file" else "Choose a different file")
            }
        }
        model.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        val imported = model.importedCount
        if (imported != null) item {
            val result = model.outcome
            val filled = result?.enriched ?: 0
            val skipped = total - imported - filled
            Text("${transactionCount(imported)} imported for review.${if (filled > 0) " $filled ${if (filled == 1) "reference" else "references"} filled in on existing transactions." else ""} $skipped ${if (skipped == 1) "row" else "rows"} skipped.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Space.sm))
            Text("Imported transactions need your review before they count toward your balance, except transfers between your accounts.")
            val batch by model.latestBatch.collectAsState(null)
            val undone = model.undone
            if (undone != null) {
                Spacer(Modifier.height(Space.sm))
                Text("Removed ${transactionCount(undone.removed)}.${if (undone.kept > 0) " Kept ${undone.kept} you already confirmed, edited or linked." else ""}",
                    style = MaterialTheme.typography.bodyMedium)
            } else if (result != null && batch?.batchId == result.batchId && batch?.remaining.let { it != null && it > 0 }) {
                Spacer(Modifier.height(Space.sm))
                OutlinedButton(onClick = { scope.launch { model.undo() } }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Undo this import") }
                Text("Removes the rows you haven't touched. Anything you've confirmed, edited or linked stays.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        else if (total > 0 && !model.saving && wide) item {
            Text("Exact duplicates are skipped. Missing categories are added.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val columnEditor: LazyListScope.() -> Unit = {
        if (total == 0 && model.mappedHeaders.isNotEmpty() && !model.saving) {
            item {
                Text("Match your columns", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.sm))
                Text("This file isn't a Notifly or Budge export. Tell Notifly which column holds each detail.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                val saved by model.savedMappings.collectAsState(emptyList())
                val usable = saved.filter(model::usable)
                if (usable.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Saved mappings", style = MaterialTheme.typography.labelLarge)
                    usable.forEach { m -> Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { model.editMapping(m) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(m.name) }
                        TextButton(onClick = { scope.launch { model.deleteMapping(m.name) } }) { Text("Delete") }
                    } }
                }
            }
            item {
                val m = model.draftMapping
                val headers = model.mappedHeaders
                val none = "None"
                val amountMode = m.debit.isNullOrBlank() && m.credit.isNullOrBlank()
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    ChoiceField("Date column", m.date.ifEmpty { "Choose a column" }, headers, label = { it }) { model.editMapping(m.copy(date = it)) }
                    ChoiceField("Date format", m.dateFormat.label, MappedDateFormat.entries, label = { it.label }) { model.editMapping(m.copy(dateFormat = it)) }
                    ChoiceField("Description column", m.description.ifEmpty { "Choose a column" }, headers, label = { it }) { model.editMapping(m.copy(description = it)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        FilterChip(amountMode, { model.editMapping(m.copy(amount = m.amount ?: "", debit = null, credit = null)) }, label = { Text("One amount column") })
                        FilterChip(!amountMode, { model.editMapping(m.copy(amount = null, debit = "", credit = "")) }, label = { Text("Debit and credit columns") })
                    }
                    if (amountMode) {
                        ChoiceField("Amount column (negative is spending)", m.amount.orEmpty().ifEmpty { "Choose a column" }, headers, label = { it }) { model.editMapping(m.copy(amount = it)) }
                    } else {
                        ChoiceField("Debit column (money out)", m.debit.orEmpty().ifEmpty { "Choose a column" }, headers, label = { it }) { model.editMapping(m.copy(debit = it)) }
                        ChoiceField("Credit column (money in)", m.credit.orEmpty().ifEmpty { "Choose a column" }, headers, label = { it }) { model.editMapping(m.copy(credit = it)) }
                    }
                    ChoiceField("Reference column (optional)", m.reference.takeUnless { it.isNullOrBlank() } ?: none, listOf(none) + headers, label = { it }) {
                        model.editMapping(m.copy(reference = it.takeIf { c -> c != none }))
                    }
                    var name by rememberSaveable { mutableStateOf("") }
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text("Save these columns as (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { scope.launch { model.applyMapping(); if (name.isNotBlank() && model.error == null) model.saveMapping(name) } },
                        enabled = m.isComplete(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Read transactions") }
                }
            }
        }
        if (total > 0 && model.mappedHeaders.isNotEmpty() && model.preview == null && !model.saving && model.importedCount == null) item {
            TextButton(onClick = model::changeMapping) { Text("Change columns") }
        }
        if (total > 0 && model.notes.isNotEmpty() && model.importedCount == null) item {
            model.notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (total > 0 && model.invalidRows.isNotEmpty() && model.importedCount == null) item {
            Text("${model.invalidRows.size} ${if (model.invalidRows.size == 1) "row" else "rows"} can't be read and won't be imported.", color = MaterialTheme.colorScheme.error)
            model.invalidRows.take(5).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (model.invalidRows.size > 5) Text("and ${model.invalidRows.size - 5} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val previewItems: LazyListScope.() -> Unit = {
        val rows = model.preview
        if (rows != null && !model.saving && model.importedCount == null) {
            item {
                val new = rows.count { it.match.kind == ImportMatchKind.NEW }
                val matched = rows.count { it.match.kind == ImportMatchKind.MATCHED }
                val possible = rows.count { it.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE }
                Text("Preview", style = MaterialTheme.typography.titleLarge)
                if (model.currencyRejected.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("${model.currencyRejected.size} ${if (model.currencyRejected.size == 1) "row" else "rows"} won't be imported: the currency doesn't match the account.",
                        color = MaterialTheme.colorScheme.error)
                    model.currencyRejected.take(5).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (model.currencyRejected.size > 5) Text("and ${model.currencyRejected.size - 5} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = model::backToAccounts) { Text("Change accounts") }
                Spacer(Modifier.height(Space.sm))
                Text("$new new · $matched already in Notifly · $possible possible ${if (possible == 1) "duplicate" else "duplicates"}")
                Text("Amount alone never counts as a match. Matched rows are left alone, and only fill in a missing reference.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(rows.filter { it.match.kind != ImportMatchKind.NEW }, key = { it.index }) { row ->
                val checked = row.index !in model.excluded
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(row.transaction.title, style = MaterialTheme.typography.bodyLarge)
                        Text(when {
                            row.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE -> "Possible duplicate of \"${row.match.existing!!.title}\""
                            row.enrichment != null -> "Already in Notifly as \"${row.match.existing!!.title}\". Fills in its reference."
                            else -> "Already in Notifly as \"${row.match.existing!!.title}\". Skipped."
                        }, style = MaterialTheme.typography.bodySmall)
                        Text(row.match.evidence.joinToString(" · ") { it.label }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (row.choosable) Switch(checked, { model.toggle(row.index) }, modifier = Modifier.semantics {
                        contentDescription = if (row.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE) "Import ${row.transaction.title}" else "Fill reference for ${row.transaction.title}"
                    })
                }
            }
        }
    }
    val mappings: LazyListScope.() -> Unit = {
        if (total > 0 && !model.saving && model.importedCount == null && model.preview == null) {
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
    val previewing = model.preview != null
    val importCount = model.preview?.count { it.match.kind == ImportMatchKind.NEW || (it.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE && it.index !in model.excluded) } ?: 0
    val actionLabel = when {
        model.importedCount != null -> "Review transactions"
        previewing -> "Import ${transactionCount(importCount)}"
        else -> "Preview import"
    }
    val enabled = model.importedCount != null || (valid && !files.busy && !demo)
    val act = {
        if (model.importedCount != null) onReview()
        else if (previewing) model.import()
        else scope.launch { model.buildPreview(assignments) }.let { }
    }
    val form: @Composable () -> Unit = {
        val content: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier, contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                if (!wide) summary()
                columnEditor()
                mappings()
                previewItems()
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
