@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular
import kotlin.time.Instant

private const val NO_DIALOG = -1L
private const val ADD_DIALOG = 0L
private const val AMOUNT_ERROR = "Enter an amount with at most two decimal places."

/** Bank's closing balance excludes installments not billed yet, so they are subtracted. Null when the card's set balance is after that day, or a plan was created after it (its purchase date is unknowable): the estimate then can't be known. */
internal fun statementEstimate(account: Account, rows: List<Transaction>, cardPlans: List<Debt>, closingOn: LocalDate, zone: TimeZone): Long? {
    val end = closingOn.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
    if (account.balanceAsOf >= end) return null
    if (cardPlans.any { it.cardAccountId == account.id && it.createdAt >= end }) return null
    val unbilled = unbilledByCard(debtStatuses(cardPlans.filter { it.cardAccountId == account.id }, emptyList(), emptyList(), closingOn))[account.id] ?: 0L
    return accountBalances(listOf(account), rows.filter { it.occurredAt < end }).single().estimate - unbilled
}

/** Charges since the closing date: current debt less installments not billed yet less what the statement still asks for (closing − paid, not clamped). Negative when the ledger is below the statement. */
internal fun chargesSinceStatement(estimateMinor: Long, unbilledMinor: Long, status: StatementStatus): Long =
    estimateMinor - unbilledMinor - (status.statement.closingBalanceMinor - status.paidMinor)

@Composable
internal fun CardStatementSection(
    account: AccountBalance, statuses: List<StatementStatus>, unbilledMinor: Long, today: LocalDate, hidden: Boolean,
    estimateOn: (LocalDate) -> Long?, save: (statement: CardStatement, done: (saved: Boolean) -> Unit) -> Unit, delete: (CardStatement) -> Unit,
) {
    val id = account.account.id
    var dialog by rememberSaveable(id) { mutableStateOf(NO_DIALOG) }
    var deleting by rememberSaveable(id) { mutableStateOf(NO_DIALOG) }
    // Each opening gets its own token, so reopening the same form after Cancel is a new session.
    var session by rememberSaveable(id) { mutableStateOf(0) }
    fun open(target: Long) { session++; dialog = target }
    val canAdd = account.account.statementDate != null
    val current = statuses.firstOrNull { it.current }
    val earlier = statuses.filter { !it.current }
    Column {
        SectionHeader("Statement", topPadding = Space.lg, action = {
            TextButton(onClick = { open(ADD_DIALOG) }, enabled = canAdd) { Text("Add statement") }
        })
        if (!canAdd) Text("Set a monthly statement day in Edit account & limit to add statements.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (current != null) CurrentStatementCard(account, current, unbilledMinor, today, hidden) { open(current.statement.id) }
        else if (canAdd) Text("Add the figures from your latest statement to see what's still due.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (earlier.isNotEmpty()) {
            Text("Earlier statements", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Space.md, bottom = Space.xs))
            earlier.forEach { EarlierStatementRow(it, hidden) { open(it.statement.id) } }
        }
    }
    val editing = statuses.firstOrNull { it.statement.id == dialog }?.statement
    if ((dialog == ADD_DIALOG && canAdd) || editing != null) CardStatementDialog(account.account, editing, statuses, today, hidden, estimateOn,
        dismiss = { dialog = NO_DIALOG }, delete = { deleting = dialog; dialog = NO_DIALOG }) { statement, done ->
            val opened = session
            // A save that finishes after Cancel must not close a dialog opened since.
            save(statement) { saved -> done(saved); if (saved && session == opened) dialog = NO_DIALOG }
        }
    val deletingStatement = statuses.firstOrNull { it.statement.id == deleting }?.statement
    if (deletingStatement != null) AlertDialog(
        onDismissRequest = { deleting = NO_DIALOG },
        title = { Text("Delete this statement?") },
        text = { Text("Its payments stay recorded. Only the statement's figures are removed.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            onClick = { delete(deletingStatement); deleting = NO_DIALOG }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = NO_DIALOG }) { Text("Cancel") } },
    )
}

@Composable
private fun CurrentStatementCard(account: AccountBalance, status: StatementStatus, unbilledMinor: Long, today: LocalDate,
                                 hidden: Boolean, edit: () -> Unit) {
    val s = status.statement
    val stillDue = status.stillDueMinor
    val overdue = status.overdue(today)
    val charges = chargesSinceStatement(account.estimate, unbilledMinor, status)
    val minimum = if (stillDue > 0 && s.minimumDueMinor > 0) {
        val amount = if (hidden) "" else " ${money(s.minimumDueMinor)}"
        if (status.minimumMet) " · Minimum$amount met" else " · Minimum${if (hidden) " due" else amount}"
    } else ""
    val line = when {
        stillDue == 0L -> "Paid · closed ${shortDate(s.closingOn)}"
        overdue -> "Overdue since ${shortDate(s.dueOn)}"
        else -> "Due ${shortDate(s.dueOn)}"
    } + minimum
    val shape = MaterialTheme.shapes.large
    // hiddenMoneyModifier only obscures pixels, so the panel speaks one description that drops amounts when hidden.
    val description = if (hidden) "Statement, $line" else listOfNotNull("Still due ${money(stillDue)}", line,
        "closing balance ${money(s.closingBalanceMinor)}", "paid since ${shortDate(s.closingOn)} ${money(status.paidMinor)}",
        charges.takeIf { it >= 0 }?.let { "charged since ${money(it)}" },
        unbilledMinor.takeIf { it > 0 }?.let { "installments not billed yet ${money(it)}" }).joinToString(", ")
    Surface(Modifier.fillMaxWidth().clip(shape).clickable(onClickLabel = "Edit statement", role = Role.Button, onClick = edit)
        .clearAndSetSemantics {
            contentDescription = description
            role = Role.Button
            onClick(label = "Edit statement") { edit(); true }
        },
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = shape) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Still due", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(stillDue), style = MaterialTheme.typography.headlineSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
            Text(line, style = MaterialTheme.typography.bodyMedium,
                color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            Column(Modifier.padding(top = Space.sm)) {
                Fact("Closing balance", money(s.closingBalanceMinor), true, hidden)
                Fact("Paid since ${shortDate(s.closingOn)}", money(status.paidMinor), true, hidden)
                if (charges >= 0) Fact("Charged since", money(charges), true, hidden)
                if (unbilledMinor > 0) Fact("Installments not billed yet", money(unbilledMinor), true, hidden)
            }
            if (charges < 0) Text("Your recorded debt is lower than this statement suggests. A charge, fee or interest may be missing; Adjust balance can match it to your bank.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EarlierStatementRow(status: StatementStatus, hidden: Boolean, edit: () -> Unit) {
    val s = status.statement
    val title = "Closed ${shortDate(s.closingOn)} ${s.closingOn.year}"
    val outcome = when (status.outcome) {
        StatementOutcome.PAID -> "Paid"
        StatementOutcome.PARTLY_PAID -> "Partly paid · rest carried to the next statement"
        else -> "Unpaid · carried to the next statement"
    }
    ListItem(onClick = edit,
        modifier = Modifier.semantics { contentDescription = listOfNotNull(title, if (hidden) null else money(s.closingBalanceMinor), outcome).joinToString(", ") },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        supportingContent = { Text(outcome, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {}) },
        trailingContent = { Text(money(s.closingBalanceMinor), style = MaterialTheme.typography.titleSmall.tabular(),
            modifier = hiddenMoneyModifier(hidden).clearAndSetSemantics {}) },
        content = { Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clearAndSetSemantics {}) })
}

/** One row per statement draft whose card still exists; a tap opens its form, so blank figures are never confirmed unseen. */
internal fun LazyListScope.statementDraftRows(s: BillsState, appLabels: Map<String, String>, open: (Long) -> Unit) {
    val cards = s.cards.associate { it.account.id to it.account.name }
    items(s.statementDrafts.filter { it.cardAccountId in cards }, key = { "statement-draft:${it.id}" }) { draft ->
        StatementDraftRow(draft, cards.getValue(draft.cardAccountId), appLabels[draft.sourceApp] ?: draft.sourceApp, s.hideAmounts) { open(draft.id) }
    }
}

@Composable
private fun StatementDraftRow(draft: StatementDraft, card: String, source: String, hidden: Boolean, open: () -> Unit) {
    val localDate = rememberLocalShortDate()
    val title = stringResource(Res.string.statement_draft_title, card)
    val details = listOfNotNull(stringResource(Res.string.statement_draft_from, source),
        draft.dueOn?.let { stringResource(Res.string.statement_draft_due, localDate(it)) },
        if (draft.closingBalanceMinor == null) stringResource(Res.string.statement_draft_no_total) else null).joinToString(" · ")
    val unverified = draft.sourceApp in LocalUnverifiedMessagingPackages.current
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
    val amount: (@Composable () -> Unit)? = draft.closingBalanceMinor?.let { { Text(money(it), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden)) } }
    ListItem(
        onClick = open,
        leadingContent = { AppIcon(draft.sourceApp, source) },
        supportingContent = { Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (stacked) amount?.invoke()
            if (unverified) UnverifiedSourceBadge()
            Text(details, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.needs_review), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        } },
        trailingContent = amount.takeUnless { stacked },
        content = { Text(title, style = MaterialTheme.typography.titleMedium) },
    )
}

/** Hosts the statement form for the draft [reviewing] names; it closes by itself once the draft is confirmed or gone. */
@Composable
internal fun StatementDraftReview(s: BillsState, model: BillsModel, appLabels: Map<String, String>, reviewing: Long?, close: () -> Unit) {
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) close() }
    val draft = s.statementDrafts.find { it.id == reviewing } ?: return
    val card = s.cards.find { it.account.id == draft.cardAccountId }?.account ?: return
    val plans = remember(s.debtStatuses) { s.debtStatuses.map { it.debt }.filter { it.billedToCard } }
    key(draft.id) {
        CardStatementDialog(card, existing = null, statuses = s.statements.filter { it.statement.cardAccountId == card.id }, today = s.today,
            hidden = s.hideAmounts, estimateOn = { day -> statementEstimate(card, s.transactions, plans, day, TimeZone.currentSystemDefault()) },
            dismiss = close, delete = { close(); model.dismissStatementDraft(draft) },
            draft = draft, draftSource = appLabels[draft.sourceApp] ?: draft.sourceApp) { statement, done ->
                model.confirmStatementDraft(draft, statement, done)
            }
    }
}

/** Zero is a real figure here, which [parseAmountMinor] rejects; blank and anything else unparsable is null. */
private fun parseStatementAmount(text: String): Long? {
    val trimmed = text.trim()
    return parseAmountMinor(trimmed) ?: 0L.takeIf { Regex("""0+(\.0{1,2})?""").matches(trimmed) }
}

@Composable
private fun CardStatementDialog(
    account: Account, existing: CardStatement?, statuses: List<StatementStatus>, today: LocalDate, hidden: Boolean,
    estimateOn: (LocalDate) -> Long?, dismiss: () -> Unit, delete: () -> Unit,
    draft: StatementDraft? = null, draftSource: String = "",
    save: (CardStatement, (Boolean) -> Unit) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    // A draft can be reviewed days later, so its cycle is the one on the day the notice came, not today's.
    val initialClosing = existing?.closingOn ?: draft?.closingOn
        ?: account.statementDate?.let { suggestedClosingOn(it, draft?.noticedOn ?: today) } ?: today.takeIf { draft == null }
    var closingDays by rememberSaveable { mutableStateOf(initialClosing?.toEpochDays()) }
    var dueDays by rememberSaveable { mutableStateOf((existing?.dueOn ?: draft?.dueOn ?: initialClosing?.let { suggestedDueOn(it, account.dueDate) })?.toEpochDays()) }
    var closingChosen by rememberSaveable { mutableStateOf(false) }
    var dueChosen by rememberSaveable { mutableStateOf(draft?.dueOn != null) }
    var balanceText by rememberSaveable { mutableStateOf((existing?.closingBalanceMinor ?: draft?.closingBalanceMinor)?.let { amountText(it) }.orEmpty()) }
    var minimumText by rememberSaveable { mutableStateOf((existing?.minimumDueMinor ?: draft?.minimumDueMinor)?.let { amountText(it) }.orEmpty()) }
    var closingError by remember { mutableStateOf<String?>(null) }
    var balanceError by remember { mutableStateOf<String?>(null) }
    var minimumError by remember { mutableStateOf<String?>(null) }
    var dueError by remember { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(0) }
    val balanceFocus = remember { FocusRequester() }
    val minimumFocus = remember { FocusRequester() }
    val closing = closingDays?.let(LocalDate::fromEpochDays)
    val due = dueDays?.let(LocalDate::fromEpochDays)
    val estimate = remember(closing, estimateOn) { closing?.let(estimateOn)?.takeIf { it >= 0 } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (draft != null) "Review statement" else if (existing == null) "Add statement" else "Edit statement") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (draft != null) Text("${account.name}, from a $draftSource notification on ${shortDate(draft.noticedOn)}. Check the figures against your statement and fill in any it left out.",
                    style = MaterialTheme.typography.bodyMedium)
                DateField(closing?.let(::dateWithYear) ?: "Choose closing date", "Closing date", "Choose closing date", closingError,
                    note = "Suggested from the card's statement day".takeIf { draft != null && draft.closingOn == null && closing != null && !closingChosen }) { picking = 1 }
                MoneyField(
                    value = balanceText, onValueChange = { balanceText = it; balanceError = null },
                    label = { Text("Closing balance") }, modifier = Modifier.fillMaxWidth().focusRequester(balanceFocus), isError = balanceError != null,
                    supportingText = when {
                        balanceError != null -> { { Text(balanceError.orEmpty()) } }
                        !hidden && estimate != null && closing != null -> { { Text("Notifly's estimate on ${shortDate(closing)}: ${money(estimate)}") } }
                        else -> null
                    },
                )
                if (!hidden && estimate != null && parseStatementAmount(balanceText) != estimate) SuggestionChip(
                    onClick = { balanceText = amountText(estimate); balanceError = null }, label = { Text("Use estimate") })
                MoneyField(
                    value = minimumText, onValueChange = { minimumText = it; minimumError = null },
                    label = { Text("Minimum due") }, modifier = Modifier.fillMaxWidth().focusRequester(minimumFocus), isError = minimumError != null,
                    supportingText = minimumError?.let { { Text(it) } },
                )
                DateField(due?.let { shortDate(it) + " ${it.year}" } ?: "Choose due date", "Due date", "Choose due date", dueError,
                    note = "Suggested from the card's due day".takeIf { draft != null && draft.dueOn == null && due != null && !dueChosen }) { picking = 2 }
            }
        },
        confirmButton = { TextButton(enabled = !saving, onClick = {
            val balance = parseStatementAmount(balanceText)
            val minimum = parseStatementAmount(minimumText)
            closingError = when {
                closing == null -> "Choose a closing date."
                closing > today -> "The closing date can't be in the future."
                statuses.any { it.statement.closingOn == closing && it.statement.id != existing?.id } -> "This card already has a statement for that closing date."
                else -> null
            }
            balanceError = if (balance == null) AMOUNT_ERROR else null
            minimumError = when {
                minimum == null -> AMOUNT_ERROR
                balance != null && minimum > balance -> "The minimum due can't be more than the closing balance."
                else -> null
            }
            dueError = when {
                due == null -> "Choose a due date."
                closing != null && due <= closing -> "The due date must be after the closing date."
                else -> null
            }
            if (balanceError != null) balanceFocus.requestFocus() else if (minimumError != null) minimumFocus.requestFocus()
            if (closingError == null && balanceError == null && minimumError == null && dueError == null && closing != null && balance != null && minimum != null && due != null) {
                saving = true
                save(CardStatement(id = existing?.id ?: 0, cardAccountId = account.id, closingOn = closing,
                    closingBalanceMinor = balance, minimumDueMinor = minimum, dueOn = due)) { saving = false }
            }
        }) { Text(if (draft != null) "Confirm" else "Save") } },
        dismissButton = {
            Row {
                if (existing != null) TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = delete) { Text("Delete") }
                if (draft != null) TextButton(enabled = !saving, onClick = delete) { Text("Dismiss draft") }
                TextButton(onClick = dismiss) { Text("Cancel") }
            }
        },
    )
    if (picking != 0) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (if (picking == 1) closing ?: today else due ?: closing ?: today).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { picking = 0 },
            confirmButton = { TextButton(onClick = {
                state.selectedDateMillis?.let { ms ->
                    val picked = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date
                    if (picking == 1) {
                        closingDays = picked.toEpochDays(); closingChosen = true; closingError = null
                        if (existing == null && !dueChosen) dueDays = suggestedDueOn(picked, account.dueDate)?.toEpochDays()
                    } else { dueDays = picked.toEpochDays(); dueChosen = true; dueError = null }
                }
                picking = 0
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = 0 }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = state) } }
    }
}

@Composable
private fun DateField(value: String, label: String, choose: String, error: String?, note: String? = null, open: () -> Unit) {
    OutlinedTextField(value, {}, readOnly = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), isError = error != null,
        supportingText = (error ?: note)?.let { { Text(it) } },
        trailingIcon = { IconTooltip(choose) { IconButton(onClick = open) {
            Icon(painterResource(Res.drawable.symbol_calendar_today), choose) } } })
}
