@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.*
import kotlinx.datetime.*
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.Space
import kotlin.time.Clock
import kotlin.time.Instant

data class ReconciliationState(val account: Account? = null, val rows: List<Transaction> = emptyList(),
    val records: List<ReconciliationRecord> = emptyList(), val hidden: Boolean = true, val loaded: Boolean = false)

class ReconciliationModel(private val accountId: Long, private val repository: ReconciliationRepository?,
    transactions: TransactionRepository, ledger: LedgerRepository, preferences: AppPreferences) : ScreenModel() {
    private val demoRecords = MutableStateFlow<List<ReconciliationRecord>>(emptyList())
    val busy = MutableStateFlow(false)
    val state = combine(ledger.observeAccounts(), transactions.observeAll(),
        repository?.observeAll() ?: demoRecords, preferences.hideAmounts) { accounts, rows, records, hide ->
        ReconciliationState(accounts.find { it.id == accountId }, rows, records.filter { it.accountId == accountId }, hide, true)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReconciliationState())

    fun save(record: ReconciliationRecord, done: () -> Unit) {
        if (!busy.compareAndSet(false, true)) return
        work {
            try {
                if (repository != null) repository.save(record)
                else demoRecords.update { listOf(record.copy(id = (it.maxOfOrNull { r -> r.id } ?: 0) + 1)) + it }
                done()
                mutableEvents.emit(UiEvent.Message(if (record.reconciled) "Reconciliation saved" else "Unresolved comparison saved"))
            } finally { busy.value = false }
        }
    }
}

@Composable
fun ReconciliationScreen(model: ReconciliationModel, open: (Transaction) -> Unit) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    val busy by model.busy.collectAsState()
    var dayText by rememberSaveable { mutableStateOf(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()) }
    val zoneId = rememberSaveable { TimeZone.currentSystemDefault().id }
    var amount by rememberSaveable { mutableStateOf("") }
    var matches by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingRecord by remember { mutableStateOf<ReconciliationRecord?>(null) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var expandedRecord by rememberSaveable { mutableStateOf<Long?>(null) }
    val day = runCatching { LocalDate.parse(dayText) }.getOrNull()
    val target = balanceInput(amount)
    val account = s.account
    var matchedEvidence by remember { mutableStateOf<List<ReconciliationEvidence>?>(null) }
    val currentEvidence = remember(account, s.rows, s.records, day, target) {
        runCatching {
            require(account != null && day != null && target != null)
            compareAccount(account, s.rows, s.records, day, TimeZone.of(zoneId), target, emptySet()).record.evidence
        }.getOrNull()
    }
    val validMatches = if (currentEvidence != null && currentEvidence == matchedEvidence) matches else emptySet()
    LaunchedEffect(currentEvidence) {
        if (matchedEvidence != currentEvidence) matches = emptySet()
        matchedEvidence = currentEvidence
    }
    val result = remember(account, s.rows, s.records, day, target, validMatches) {
        runCatching {
            require(account != null && day != null && target != null) { "Enter a date and a balance with at most two decimal places." }
            require(day <= Clock.System.now().toLocalDateTime(TimeZone.of(zoneId)).date) { "Choose today or an earlier date." }
            compareAccount(account, s.rows, s.records, day, TimeZone.of(zoneId), target, validMatches)
        }
    }
    val comparison = result.getOrNull()
    val record = comparison?.record
    LaunchedEffect(record) {
        if (pendingRecord != null && pendingRecord != record) pendingRecord = null
    }
    val stackFacts = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f ||
        (listOfNotNull(record) + s.records).any { maxOf(money(it.ledgerMinor).length, money(it.externalMinor).length, money(it.differenceMinor).length) > 12 }
    val failure = result.exceptionOrNull()?.message
    val localDate: (Long) -> String = { dateWithYear(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.of(zoneId)).date) }
    Column(Modifier.fillMaxSize()) {
        ReadErrorBanner(read.failed, model::retryRead)
        if (!s.loaded) { LoadingIndicator(); return@Column }
        if (account == null) { Text("This account no longer exists."); return@Column }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item {
                Text(account.name, style = MaterialTheme.typography.titleLarge)
                Text("Compare your statement with your confirmed transactions. Saving a comparison never changes your balance.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                OutlinedButton(onClick = { showDate = true }, enabled = !busy) { Text("Statement date: ${day?.let(::dateWithYear) ?: dayText}") }
                Text("End of day · $zoneId", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { MoneyField(value = amount, onValueChange = { amount = it; attempted = false }, signed = true,
                label = { Text(if (account.type == AccountType.CARD) "Statement debt owed" else "Statement balance") },
                modifier = Modifier.fillMaxWidth(), isError = attempted && target == null) }
            if (failure != null && (attempted || target != null)) item {
                Text(failure, color = MaterialTheme.colorScheme.error)
                if (matches.isNotEmpty()) TextButton(onClick = { matches = emptySet() }) { Text("Clear matches and compare again") }
            }
            if (comparison != null && record != null) {
                item {
                    val start = if (record.startMillis == Long.MIN_VALUE) "all recorded transactions" else localDate(record.startMillis)
                    Text("Match transactions since $start", style = MaterialTheme.typography.titleMedium)
                    Fact("Original starting balance", money(record.anchorMinor), true, s.hidden, stackValue = stackFacts)
                    Fact("Ledger at end of day", money(record.ledgerMinor), true, s.hidden, stackValue = stackFacts)
                    Fact("Statement balance", money(record.externalMinor), true, s.hidden, stackValue = stackFacts)
                    Fact("Difference (statement − ledger)", money(record.differenceMinor), true, s.hidden, stackValue = stackFacts)
                    Fact("Unmatched confirmed movements", money(comparison.unmatchedMinor), true, s.hidden, stackValue = stackFacts)
                    Fact("Transfer fees included in ledger", money(comparison.transferFeesMinor), true, s.hidden, stackValue = stackFacts)
                    Text(when {
                        record.differenceMinor != 0L -> "The balances differ. Check unmatched transactions, dates, missing transactions and fees. No adjustment will be created."
                        comparison.confirmed.any { it.id !in validMatches } -> "The balances agree. Match the remaining confirmed transactions against your statement."
                        else -> "The balances agree and all confirmed transactions in this period are matched."
                    }, style = MaterialTheme.typography.bodyMedium)
                    Text("${validMatches.size} of ${comparison.confirmed.size} matched · ${comparison.review.size} in review, not counted",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (comparison.excluded > 0) Text("${comparison.excluded} duplicates or unsupported-currency transactions are not counted.",
                        style = MaterialTheme.typography.bodySmall)
                }
                items(comparison.confirmed, key = { "confirmed:${it.id}" }) { row ->
                    TransactionRow(row, emptyMap(), open = { open(row) }, hideAmount = s.hidden, stackAmount = true,
                        trailingAction = {
                            Checkbox(checked = row.id in validMatches, enabled = !busy, onCheckedChange = { checked ->
                                matches = if (checked) validMatches + row.id else validMatches - row.id
                            }, modifier = Modifier.semantics { contentDescription = "Match ${row.title} to statement" })
                        })
                }
                if (comparison.confirmed.isEmpty()) item { Text("No confirmed transactions to match in this period.") }
                if (comparison.review.isNotEmpty()) item { SectionHeader("In review · not counted") }
                items(comparison.review, key = { "review:${it.id}" }) { row ->
                    TransactionRow(row, emptyMap(), open = { open(row) }, hideAmount = s.hidden, stackAmount = true)
                }
            }
            if (s.records.isNotEmpty()) item { SectionHeader("Saved comparisons") }
            s.records.forEach { saved ->
              item(key = "saved:${saved.id}") {
                val status = if (saved.changed) "Changed" else if (saved.reconciled) "Reconciled" else "Unresolved"
                ListItem(content = { Text("${saved.day} · $status") }, supportingContent = {
                    Column {
                        Text("${saved.matchedIds.size} matched · ${saved.zone}")
                        Text(if (saved.changed) "Financial evidence changed. Start a fresh comparison." else "Original saved comparison")
                        Fact("Original ledger", money(saved.ledgerMinor), true, s.hidden, stackValue = stackFacts)
                        Fact("Original statement", money(saved.externalMinor), true, s.hidden, stackValue = stackFacts)
                        Fact("Original difference", money(saved.differenceMinor), true, s.hidden, stackValue = stackFacts)
                        TextButton(onClick = { expandedRecord = saved.id.takeUnless { expandedRecord == saved.id } }) {
                            Text(if (expandedRecord == saved.id) "Hide original transactions" else "View original transactions")
                        }
                    }
                })
              }
              if (expandedRecord == saved.id) items(saved.evidence, key = { "saved:${saved.id}:${it.id}" }) { evidence ->
                  ListItem(content = { Text("Transaction #${evidence.id} · ${if (evidence.id in saved.matchedIds) "Matched" else "Not matched"}") },
                      supportingContent = {
                          Column {
                              Text("${dateWithYear(Instant.fromEpochMilliseconds(evidence.atMillis).toLocalDateTime(TimeZone.of(saved.zone)).date)} · ${evidence.type.lowercase()} · ${evidence.status.lowercase().replace('_', ' ')}")
                              if (evidence.currency == "PHP") {
                                  Fact("Original amount", money(evidence.amountMinor), true, s.hidden, stackValue = stackFacts)
                                  if (evidence.feeMinor > 0) Fact("Original fee", money(evidence.feeMinor), true, s.hidden, stackValue = stackFacts)
                              } else Text("Unsupported currency · not counted")
                          }
                      })
              }
            }
        }
        Button(onClick = { attempted = true; if (record != null) pendingRecord = record },
            enabled = !busy && !read.failed, modifier = Modifier.fillMaxWidth().padding(Space.lg)) {
            Text(if (busy) "Saving…" else if (record?.reconciled == true) "Save reconciliation" else "Save unresolved comparison")
        }
    }
    pendingRecord?.let { pending -> AlertDialog(onDismissRequest = { if (!busy) pendingRecord = null },
        title = { Text(if (pending.reconciled) "Save reconciliation?" else "Save unresolved comparison?") },
        text = { Text("This saves your statement matches and the original comparison. Your balance and transaction confirmation states stay unchanged.") },
        confirmButton = { TextButton(enabled = !busy, onClick = { model.save(pending) { pendingRecord = null; matches = emptySet() } }) { Text("Save") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { pendingRecord = null }) { Text("Cancel") } }) }
    if (showDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = day?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { showDate = false }, confirmButton = { TextButton(onClick = {
            picker.selectedDateMillis?.let { dayText = Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date.toString(); matches = emptySet() }
            showDate = false
        }) { Text("OK") } }, dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } }) {
            PickerTypography { DatePicker(picker) }
        }
    }
}
