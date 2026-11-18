package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.Account
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** Purchase actions reuse confirmed receipt transactions, so linking never creates another movement. */
@Composable
internal fun PurchaseActions(
    purchase: Transaction,
    receipts: List<Transaction>,
    accounts: List<Account>,
    linkedReceiptIds: Set<Long>,
    hasShare: Boolean,
    personalRemaining: Long,
    friendRemaining: Long,
    onLink: (Long, Long, Long) -> Unit,
    onShare: (String, Long) -> Unit,
    onRecord: (Long, Instant, Long, Long) -> Unit,
) {
    var action by rememberSaveable(purchase.id) { mutableStateOf("") }
    var receiptId by rememberSaveable(purchase.id) { mutableStateOf<Long?>(null) }
    var personal by rememberSaveable(purchase.id) { mutableStateOf("") }
    var friend by rememberSaveable(purchase.id) { mutableStateOf("") }
    var name by rememberSaveable(purchase.id) { mutableStateOf("") }
    var share by rememberSaveable(purchase.id) { mutableStateOf("") }
    var error by rememberSaveable(purchase.id) { mutableStateOf<String?>(null) }
    var accountId by rememberSaveable(purchase.id) { mutableStateOf<Long?>(null) }
    val now = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()) }
    var date by rememberSaveable(purchase.id) { mutableStateOf(now.date.toString()) }
    var time by rememberSaveable(purchase.id) { mutableStateOf(now.time.toString().take(5)) }
    val accountNames = accounts.associate { it.id to it.name }
    val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    fun label(receipt: Transaction): String {
        val day = receipt.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date
        return "${receipt.title} · ${money(receipt.amountMinor)} · ${accountNames[receipt.accountId].orEmpty()} · $day"
    }
    val candidates = receipts.filter { it.id !in linkedReceiptIds && it.id != purchase.id }
    val selected = candidates.firstOrNull { it.id == receiptId }
    TextButton(onClick = { action = "refund" }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Link refund") }
    TextButton(onClick = { action = "record"; personal = ""; friend = "0"; error = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Record refund") }
    TextButton(onClick = { action = "share" }, enabled = !hasShare, modifier = Modifier.heightIn(min = 48.dp)) { Text("Create shared expense IOU") }
    if (action == "refund") AlertDialog(
        onDismissRequest = { action = "" },
        title = { Text("Link refund") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Choose a confirmed receipt. It stays on the account and date where it was received.")
            if (candidates.isEmpty()) Text("No eligible receipts. Use Record refund to add one.")
            else ChoiceField("Receipt", selected?.let(::label) ?: "Choose a receipt", candidates, searchable = true,
                searchText = ::label, label = ::label) { receipt ->
                receiptId = receipt.id
                personal = amountText(receipt.amountMinor)
                friend = "0"
                error = null
            }
            if (selected != null && hasShare) {
                Text("Allocate ${money(selected.amountMinor)} between your share and your friend's share.")
                OutlinedTextField(value = personal, onValueChange = { personal = it; error = null }, label = { Text(if (hasShare) "Your share" else "Refund amount") }, keyboardOptions = decimal, singleLine = true)
                OutlinedTextField(value = friend, onValueChange = { friend = it; error = null }, label = { Text("Friend's share") }, keyboardOptions = decimal, singleLine = true)
                Text("A refund of your friend's share reduces their IOU. Any overpayment becomes payable to them.")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } },
        confirmButton = { TextButton(enabled = selected != null, onClick = {
            val mine = parseFeeMinor(personal)
            val theirs = if (hasShare) parseFeeMinor(friend) else 0L
            if (mine == null || theirs == null || selected == null || mine > selected.amountMinor || theirs != selected.amountMinor - mine || mine > personalRemaining || theirs > friendRemaining) {
                error = if ((mine ?: 0) > personalRemaining || (theirs ?: 0) > friendRemaining) "The allocation exceeds the remaining share." else "Enter valid amounts that add up to the refund."
            } else { onLink(selected.id, mine, theirs); action = "" }
        }) { Text("Link refund") } },
        dismissButton = { TextButton(onClick = { action = "" }) { Text("Cancel") } },
    )
    if (action == "record") AlertDialog(onDismissRequest = { action = "" }, title = { Text("Record refund?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Choose the receiving account and enter the returned amounts. This records and confirms the receipt.")
            AccountPicker("Receiving account", accountId, accounts.filterNot { it.archived }) { accountId = it; error = null }
            DateTimeFields(date, time, { date = it }, { time = it })
            OutlinedTextField(value = personal, onValueChange = { personal = it; error = null }, label = { Text(if (hasShare) "Your share" else "Refund amount") }, keyboardOptions = decimal, singleLine = true)
            if (hasShare) OutlinedTextField(value = friend, onValueChange = { friend = it; error = null }, label = { Text("Friend's share") }, keyboardOptions = decimal, singleLine = true)
            if (hasShare) Text("A refund of your friend's share reduces their IOU. Any overpayment becomes payable to them.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } }, confirmButton = { TextButton(onClick = {
            val mine = parseFeeMinor(personal)
            val theirs = if (hasShare) parseFeeMinor(friend) else 0L
            val at = runCatching { LocalDate.parse(date).atTime(LocalTime.parse(time)).toInstant(TimeZone.currentSystemDefault()) }.getOrNull()
            val account = accountId
            if (account == null || at == null || mine == null || theirs == null || mine > Long.MAX_VALUE - theirs || mine + theirs == 0L || mine > personalRemaining || theirs > friendRemaining)
                error = if ((mine ?: 0) > personalRemaining || (theirs ?: 0) > friendRemaining) "The allocation exceeds the remaining share." else "Choose an account and date, and enter valid refund amounts."
            else { onRecord(account, at, mine, theirs); action = "" }
        }) { Text("Record refund") } }, dismissButton = { TextButton(onClick = { action = "" }) { Text("Cancel") } })
    if (action == "share") AlertDialog(
        onDismissRequest = { action = "" }, title = { Text("Create shared expense IOU?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Record the part someone owes you. This reduces your spending and does not move money again.")
            OutlinedTextField(value = name, onValueChange = { name = it; error = null }, label = { Text("Person") }, singleLine = true)
            OutlinedTextField(value = share, onValueChange = { share = it; error = null }, label = { Text("Their share") }, keyboardOptions = decimal, singleLine = true)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } },
        confirmButton = { TextButton(onClick = {
            val amount = parseAmountMinor(share)
            if (name.isBlank() || amount == null || amount > personalRemaining) error = "Enter a person and an amount up to the remaining personal share."
            else { onShare(name.trim(), amount); action = "" }
        }) { Text("Create IOU") } }, dismissButton = { TextButton(onClick = { action = "" }) { Text("Cancel") } },
    )
}
