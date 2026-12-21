@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.MAX_SPLIT_LINES
import ph.notifly.domain.model.SplitLine
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.splitLineError
import ph.notifly.domain.model.splitRemaining
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

/**
 * Allocates one purchase across several lines. [rows] is the purchase as stored (anchor first); nothing is written until
 * [onSave], which receives lines that already add up to the exact total. Cancelling changes nothing.
 */
@Composable
internal fun SplitEditorSheet(rows: List<Transaction>, categories: List<Category>, saving: Boolean, error: String?,
                              onSave: (List<SplitLine>) -> Unit, onDismiss: () -> Unit) {
    val anchor = rows.first()
    val total = rows.sumOf { it.amountMinor }
    val resplit = rows.size > 1
    val currency = anchor.currency
    var amounts by rememberSaveable { mutableStateOf(if (resplit) rows.map { amountText(it.amountMinor, currency) } else listOf(amountText(total, currency), "")) }
    var names by rememberSaveable { mutableStateOf(if (resplit) rows.map { it.category } else listOf(anchor.category, anchor.category)) }
    // 0 marks a line that adds a new row; every other value is the stored row the line continues.
    var rowIds by rememberSaveable { mutableStateOf(if (resplit) rows.map { it.id } else listOf(anchor.id, 0L)) }
    var notes by rememberSaveable { mutableStateOf(if (resplit) rows.map { it.note } else listOf(anchor.note, "")) }
    val choices = categories.filter { !it.archived && it.type == anchor.type }
    val byName = choices.associateBy { it.name }
    fun categoryId(index: Int): Long? = byName[names[index]]?.id
        ?: rows.getOrNull(index)?.takeIf { it.category == names[index] }?.categoryId
        ?: anchor.categoryId.takeIf { anchor.category == names[index] }
    val parsed = amounts.map { parseAmountMinor(it, currency) }
    val remaining = splitRemaining(total, amounts.mapIndexed { i, text -> if (text.isBlank()) 0L else parsed[i] })
    val lines = names.indices.map { SplitLine(parsed[it] ?: 0L, names[it], categoryId(it), notes[it], rowIds[it].takeIf { id -> id > 0 }) }
    val minimum = if (resplit) 1 else 2
    val problem = if (parsed.any { it == null }) "Enter every amount." else splitLineError(total, lines, minimum)
    val parentNames = choices.associate { it.id to it.name }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    FoldAwareBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text(if (resplit) "Edit split" else "Split purchase", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
            Text("Divide ${money(total, currency)} across up to $MAX_SPLIT_LINES lines. The total, date, account and review status stay the same." +
                if (anchor.captureId != null || !anchor.identifiers.isNullOrEmpty()) " Line 1 keeps this transaction's capture details." else "",
                style = MaterialTheme.typography.bodyMedium, color = muted)
            lines.indices.forEach { index ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Line ${index + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                        if (remaining != null && remaining > 0) TextButton(onClick = {
                            amounts = amounts.toMutableList().also { it[index] = amountText((parsed[index] ?: 0L) + remaining, currency) }
                        }) { Text("Use remaining") }
                        if (index > 0 && lines.size > minimum) TextButton(onClick = {
                            amounts = amounts.filterIndexed { i, _ -> i != index }
                            names = names.filterIndexed { i, _ -> i != index }
                            rowIds = rowIds.filterIndexed { i, _ -> i != index }
                            notes = notes.filterIndexed { i, _ -> i != index }
                        }) { Text("Remove") }
                    }
                    MoneyField(amounts[index], { value -> amounts = amounts.toMutableList().also { it[index] = value } },
                        currency = currency, label = { Text("Line ${index + 1} amount") }, modifier = Modifier.fillMaxWidth())
                    CategoryField(names[index], choices.map { it.name },
                        choices.mapNotNull { c -> parentNames[c.parentId]?.let { c.name to it } }.toMap(),
                        choices.associate { it.name to it.id }, suggestionIds = emptySet()) { name ->
                        names = names.toMutableList().also { it[index] = name }
                    }
                    OutlinedTextField(notes[index], { value -> notes = notes.toMutableList().also { it[index] = value } },
                        label = { Text("Line ${index + 1} note") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
            }
            OutlinedButton(enabled = lines.size < MAX_SPLIT_LINES && !saving, onClick = {
                amounts = amounts + ""; names = names + anchor.category; notes = notes + ""; rowIds = rowIds + 0L
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add line") }
            val summary = when {
                remaining == null -> "Remaining: enter every amount"
                remaining == 0L -> "Fully allocated"
                remaining > 0 -> "Remaining ${money(remaining, currency)}"
                else -> "Over by ${money(-remaining, currency)}"
            }
            Text(summary, style = MaterialTheme.typography.titleMedium.tabular(),
                color = if (remaining == 0L) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            (error ?: problem.takeIf { remaining == 0L })?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") }
                Button(enabled = problem == null && !saving, onClick = { onSave(lines) }) { Text(if (saving) "Saving…" else "Save split") }
            }
        }
    }
}
