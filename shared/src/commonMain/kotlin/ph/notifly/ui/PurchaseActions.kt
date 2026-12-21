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
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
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
    val exceeds = stringResource(Res.string.refund_exceeds)
    val invalidLink = stringResource(Res.string.refund_invalid_link)
    val invalidRecord = stringResource(Res.string.refund_invalid_record)
    val invalidShare = stringResource(Res.string.iou_invalid)
    val pesoOnly = stringResource(Res.string.refund_peso_only)
    val cancel = stringResource(Res.string.cancel)
    val shareLabel = stringResource(if (hasShare) Res.string.refund_your_share else Res.string.refund_amount)
    val friendShare = stringResource(Res.string.refund_friend_share)
    val friendNote = stringResource(Res.string.refund_friend_note)
    val candidates = receipts.filter { it.id !in linkedReceiptIds && it.id != purchase.id && it.currency == purchase.currency }
    val selected = candidates.firstOrNull { it.id == receiptId }
    TextButton(onClick = { action = "refund" }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.refund_link)) }
    TextButton(onClick = { action = "record"; personal = ""; friend = "0"; error = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.refund_record)) }
    TextButton(onClick = { action = "share" }, enabled = !hasShare, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.iou_create_action)) }
    if (action == "refund") AlertDialog(
        onDismissRequest = { action = "" },
        title = { Text(stringResource(Res.string.refund_link)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.refund_link_body))
            if (candidates.isEmpty()) Text(stringResource(Res.string.refund_none))
            else ChoiceField(stringResource(Res.string.refund_receipt), selected?.let(::label) ?: stringResource(Res.string.refund_choose_receipt), candidates, searchable = true,
                searchText = ::label, label = ::label) { receipt ->
                receiptId = receipt.id
                personal = amountText(receipt.amountMinor)
                friend = "0"
                error = null
            }
            if (selected != null && hasShare) {
                Text(stringResource(Res.string.refund_allocate, money(selected.amountMinor)))
                OutlinedTextField(value = personal, onValueChange = { personal = it; error = null }, label = { Text(shareLabel) }, keyboardOptions = decimal, singleLine = true)
                OutlinedTextField(value = friend, onValueChange = { friend = it; error = null }, label = { Text(friendShare) }, keyboardOptions = decimal, singleLine = true)
                Text(friendNote)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } },
        confirmButton = { TextButton(enabled = selected != null, onClick = {
            val mine = parseFeeMinor(personal)
            val theirs = if (hasShare) parseFeeMinor(friend) else 0L
            if (mine == null || theirs == null || selected == null || mine > selected.amountMinor || theirs != selected.amountMinor - mine || mine > personalRemaining || theirs > friendRemaining) {
                error = if ((mine ?: 0) > personalRemaining || (theirs ?: 0) > friendRemaining) exceeds else invalidLink
            } else { onLink(selected.id, mine, theirs); action = "" }
        }) { Text(stringResource(Res.string.refund_link)) } },
        dismissButton = { TextButton(onClick = { action = "" }) { Text(cancel) } },
    )
    if (action == "record") AlertDialog(onDismissRequest = { action = "" }, title = { Text(stringResource(Res.string.refund_record_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.refund_record_body))
            AccountPicker(stringResource(Res.string.refund_receiving_account), accountId, accounts.filterNot { it.archived }) { accountId = it; error = null }
            DateTimeFields(date, time, { date = it }, { time = it })
            OutlinedTextField(value = personal, onValueChange = { personal = it; error = null }, label = { Text(shareLabel) }, keyboardOptions = decimal, singleLine = true)
            if (hasShare) OutlinedTextField(value = friend, onValueChange = { friend = it; error = null }, label = { Text(friendShare) }, keyboardOptions = decimal, singleLine = true)
            if (hasShare) Text(friendNote)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } }, confirmButton = { TextButton(onClick = {
            val mine = parseFeeMinor(personal)
            val theirs = if (hasShare) parseFeeMinor(friend) else 0L
            val at = runCatching { LocalDate.parse(date).atTime(LocalTime.parse(time)).toInstant(TimeZone.currentSystemDefault()) }.getOrNull()
            val account = accountId
            if (accounts.find { it.id == account }?.currency.let { it != null && it != purchase.currency }) error = pesoOnly
            else if (account == null || at == null || mine == null || theirs == null || mine > Long.MAX_VALUE - theirs || mine + theirs == 0L || mine > personalRemaining || theirs > friendRemaining)
                error = if ((mine ?: 0) > personalRemaining || (theirs ?: 0) > friendRemaining) exceeds else invalidRecord
            else { onRecord(account, at, mine, theirs); action = "" }
        }) { Text(stringResource(Res.string.refund_record)) } }, dismissButton = { TextButton(onClick = { action = "" }) { Text(cancel) } })
    if (action == "share") AlertDialog(
        onDismissRequest = { action = "" }, title = { Text(stringResource(Res.string.iou_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.iou_body))
            OutlinedTextField(value = name, onValueChange = { name = it; error = null }, label = { Text(stringResource(Res.string.iou_person)) }, singleLine = true)
            OutlinedTextField(value = share, onValueChange = { share = it; error = null }, label = { Text(stringResource(Res.string.iou_their_share)) }, keyboardOptions = decimal, singleLine = true)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } },
        confirmButton = { TextButton(onClick = {
            val amount = parseAmountMinor(share)
            if (name.isBlank() || amount == null || amount > personalRemaining) error = invalidShare
            else { onShare(name.trim(), amount); action = "" }
        }) { Text(stringResource(Res.string.iou_create)) } }, dismissButton = { TextButton(onClick = { action = "" }) { Text(cancel) } },
    )
}
