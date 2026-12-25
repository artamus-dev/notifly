package ph.notifly.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val GCASH = "com.globe.gcash.android"
private const val MAYA = "com.paymaya"

private const val DEMO_LOAN_IN = "Shopee SLoan cash out"
private const val DEMO_LOAN_PAYMENT = "SLoan payment"
private const val DEMO_FAMILY_PAYMENT = "GCash to Mama"
private const val DEMO_LENT = "Sent to Jun"

private const val DEMO_CARD_ID = 3L
private const val DEMO_FEE_CATEGORY = "Card interest and fees"
private const val DEMO_DOLLAR_ID = 5L
private const val DEMO_STATEMENT_DAY = 5
private const val DEMO_DUE_DAY = 25

/** The demo card's latest closing date that leaves at least one day before [today] for a payment. */
private fun demoClosingOn(today: LocalDate): LocalDate {
    val closing = suggestedClosingOn(DEMO_STATEMENT_DAY, today)
    return if (closing < today) closing else suggestedClosingOn(DEMO_STATEMENT_DAY, closing.minus(1, DateTimeUnit.DAY))
}

private class DemoExpense(val title: String, val category: String, val app: String, val lowPesos: Int, val highPesos: Int)

private val DEMO_EXPENSES = listOf(
    DemoExpense("SM Supermarket", "Food", GCASH, 800, 3200), DemoExpense("Jollibee", "Food", MAYA, 150, 650),
    DemoExpense("Grab", "Transport", GCASH, 120, 480), DemoExpense("Shell", "Transport", MAYA, 1000, 2500),
    DemoExpense("Meralco", "Bills", GCASH, 2200, 4800), DemoExpense("Globe Load", "Bills", GCASH, 99, 599),
    DemoExpense("Lazada", "Shopping", MAYA, 300, 2800), DemoExpense("Starbucks", "Food", GCASH, 180, 380),
)

/** A fresh, randomized month: salary, everyday spending, a transfer, and a few items still awaiting review. */
fun demoRows(random: Random = Random.Default): List<Transaction> {
    val now = Clock.System.now()
    fun ago(maxDays: Int) = now - random.nextInt(0, maxDays * 24 * 60).minutes
    fun pesos(low: Int, high: Int) = random.nextLong(low.toLong(), high.toLong() + 1) * 100 + random.nextLong(0, 100)
    fun expense(status: TransactionStatus, maxDays: Int) = DEMO_EXPENSES.random(random).let {
        Transaction(title = it.title, amountMinor = pesos(it.lowPesos, it.highPesos), type = TransactionType.EXPENSE,
            status = status, category = it.category, occurredAt = ago(maxDays), sourceApp = it.app, captureId = null, accountId = if (it.app == GCASH) 1 else 2)
    }
    val expenses = List(14) { expense(TransactionStatus.CONFIRMED, 28) }
    val pending = List(3) { expense(TransactionStatus.NEEDS_REVIEW, 2) }
    val salary = Transaction(title = "ACME Corp payroll", amountMinor = pesos(28000, 42000), type = TransactionType.INCOME,
        status = TransactionStatus.CONFIRMED, category = "Income", occurredAt = now - random.nextInt(10, 15).days,
        sourceApp = GCASH, captureId = null, accountId = 1)
    val cashIns = listOf(GCASH to "GCash cash in", MAYA to "Maya cash in").map { (app, title) ->
        Transaction(title = title, amountMinor = pesos(6000, 12000), type = TransactionType.INCOME, status = TransactionStatus.CONFIRMED,
            category = "Income", occurredAt = ago(26), sourceApp = app, captureId = null, accountId = if (app == GCASH) 1 else 2)
    }
    val freelance = Transaction(title = "Freelance payment", amountMinor = pesos(3500, 9000), type = TransactionType.INCOME,
        status = TransactionStatus.CONFIRMED, category = "Income", occurredAt = ago(6), sourceApp = GCASH, captureId = null, accountId = 1)
    val refund = Transaction(title = "Lazada refund", amountMinor = pesos(200, 900), type = TransactionType.INCOME,
        status = TransactionStatus.NEEDS_REVIEW, category = "Income", occurredAt = ago(1), sourceApp = MAYA, captureId = null, accountId = 2)
    val transfer = Transaction(title = "GCash to Maya", amountMinor = pesos(2000, 5000), type = TransactionType.TRANSFER,
        status = TransactionStatus.CONFIRMED, category = "Transfer", occurredAt = ago(20), sourceApp = GCASH, captureId = null,
        fromApp = GCASH, toApp = MAYA, toAccountId = 2, accountId = 1, feeMinor = 1_500)
    val cardPayment = Transaction(title = "GCash to credit card", amountMinor = 500_000, type = TransactionType.TRANSFER,
        status = TransactionStatus.CONFIRMED, category = "Transfer", sourceApp = GCASH, captureId = null, fromApp = GCASH,
        toAccountId = DEMO_CARD_ID, accountId = 1,
        occurredAt = minOf(now, demoClosingOn(now.toLocalDateTime(TimeZone.currentSystemDefault()).date).plus(1, DateTimeUnit.DAY)
            .atTime(12, 0).toInstant(TimeZone.currentSystemDefault())))
    // Fixed debt activity that DemoDebts links by title: a loan that arrived, payments made and pending, money lent.
    fun debtRow(title: String, minor: Long, type: TransactionType, status: TransactionStatus, category: String, at: Instant) =
        Transaction(title = title, amountMinor = minor, type = type, status = status, category = category, occurredAt = at,
            sourceApp = GCASH, captureId = null, accountId = 1)
    val debtRows = listOf(
        debtRow(DEMO_LOAN_IN, 1_800_000, TransactionType.INCOME, TransactionStatus.CONFIRMED, LOAN_CATEGORY, now - 150.days),
        debtRow(DEMO_LOAN_PAYMENT, 185_000, TransactionType.EXPENSE, TransactionStatus.CONFIRMED, DEBT_PAYMENTS_CATEGORY, now - 26.days),
        debtRow(DEMO_LOAN_PAYMENT, 185_000, TransactionType.EXPENSE, TransactionStatus.NEEDS_REVIEW, DEBT_PAYMENTS_CATEGORY, now - 1.days),
        debtRow(DEMO_FAMILY_PAYMENT, 50_000, TransactionType.EXPENSE, TransactionStatus.CONFIRMED, DEBT_PAYMENTS_CATEGORY, now - 9.days),
        debtRow(DEMO_LENT, 350_000, TransactionType.EXPENSE, TransactionStatus.CONFIRMED, LOAN_CATEGORY, now - 12.days),
    )
    val cardCharge = Transaction(title = "Finance charge", amountMinor = 18_550, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
        category = DEMO_FEE_CATEGORY, occurredAt = now - 6.days, sourceApp = null, captureId = null, accountId = DEMO_CARD_ID)
    val pesoRows = (expenses + pending + cashIns + salary + freelance + refund + transfer + cardPayment + cardCharge + debtRows + demoHistory(now, random, ::pesos))
        .sortedByDescending { it.occurredAt }
        .mapIndexed { index, row -> row.copy(id = index + 1L) }
    return pesoRows + demoDollarRows(now, pesoRows.size + 1L)
}

/** Fixed, synthetic dollar activity on [DEMO_DOLLAR_ID]; it takes no random draws, so the peso rows of a seed never change. */
private fun demoDollarRows(now: Instant, firstId: Long): List<Transaction> = listOf(
    Triple("Client invoice", 120_000L to TransactionType.INCOME, "Income" to 20),
    Triple("Figma", 1_500L to TransactionType.EXPENSE, "Bills" to 12),
    Triple("Amazon", 4_299L to TransactionType.EXPENSE, "Shopping" to 4),
).mapIndexed { i, (title, amount, rest) ->
    Transaction(id = firstId + i, title = title, amountMinor = amount.first, type = amount.second, status = TransactionStatus.CONFIRMED,
        category = rest.first, occurredAt = now - rest.second.days, sourceApp = null, captureId = null, accountId = DEMO_DOLLAR_ID, currency = "USD")
}

/** About a year of confirmed history, all dated before the randomized block so the top of every screen is unchanged. */
private fun demoHistory(now: Instant, random: Random, pesos: (Int, Int) -> Long): List<Transaction> {
    val zone = TimeZone.currentSystemDefault()
    val cutoff = now.toLocalDateTime(zone).date.minus(29, DateTimeUnit.DAY)
    val first = cutoff.minus(12, DateTimeUnit.MONTH).let { LocalDate(it.year, it.month, 1) }
    fun row(title: String, minor: Long, type: TransactionType, category: String, date: LocalDate, app: String) =
        Transaction(title = title, amountMinor = minor, type = type, status = TransactionStatus.CONFIRMED, category = category,
            occurredAt = date.atTime(12, 0).toInstant(zone), sourceApp = app, captureId = null, accountId = if (app == GCASH) 1 else 2)
    val out = mutableListOf<Transaction>()
    var payday = cutoff
    while (payday.dayOfWeek != DayOfWeek.MONDAY) payday = payday.minus(1, DateTimeUnit.DAY)
    while (payday >= first) {
        out += row("ACME Corp payroll", pesos(28000, 42000), TransactionType.INCOME, "Income", payday, GCASH)
        payday = payday.minus(14, DateTimeUnit.DAY)
    }
    var month = first
    while (month <= cutoff) {
        val length = month.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY).day
        listOf("Meralco" to (8 to (2200 to 4800)), "Globe Postpaid" to (15 to (999 to 1499))).forEach { (title, bill) ->
            val date = LocalDate(month.year, month.month, minOf(bill.first, length))
            if (date <= cutoff) out += row(title, pesos(bill.second.first, bill.second.second), TransactionType.EXPENSE, "Bills", date, GCASH)
        }
        repeat(15) {
            val date = month.plus(random.nextInt(0, length), DateTimeUnit.DAY)
            if (date <= cutoff) DEMO_EXPENSES.random(random).let { out += row(it.title, pesos(it.lowPesos, it.highPesos), TransactionType.EXPENSE, it.category, date, it.app) }
        }
        month = month.plus(1, DateTimeUnit.MONTH)
    }
    return out
}

/** Isolated, explicitly selected demo data; never inserted into the user's ledger. */
class DemoTransactions(initial: List<Transaction> = listOf(
    Transaction(1, "ACME CORP", 4_800_000_000, type = TransactionType.INCOME, status = TransactionStatus.CONFIRMED,
        category = "Income", occurredAt = Clock.System.now(), sourceApp = "GCash", captureId = null, accountId = 1),
    Transaction(2, "SM Supermarket", 245050, type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW,
        category = "Shopping", occurredAt = Clock.System.now(), sourceApp = "GCash", captureId = null, accountId = 1),
), private val bills: BillRepository? = null, private val debts: DebtRepository? = null) : TransactionRepository {
    private val rows = MutableStateFlow(initial)
    private var nextId = (rows.value.maxOfOrNull { it.id } ?: 0L) + 1L
    private val refunds = MutableStateFlow(emptyList<PurchaseRefund>())
    private val shares = MutableStateFlow(emptyList<PurchaseShare>())
    private val exclusions = MutableStateFlow(emptyList<MissionTransactionExclusion>())
    private val tags = MutableStateFlow(emptyList<Tag>())
    private val tagLinks = MutableStateFlow(emptyMap<Long, Set<Long>>())
    private var nextTagId = 1L
    internal var planner: PlannerRepository? = null
    init { (debts as? DemoDebts)?.transactions = this }
    override fun observeTags() = tags.map { list -> list.sortedBy { it.name.lowercase() } }
    override fun observeTransactionTags() = tagLinks
    private fun uniqueTagName(name: String, ownId: Long = 0): String = validTagName(name).also { clean ->
        require(tags.value.none { it.id != ownId && tagKey(it.name) == tagKey(clean) }) { "A tag with this name already exists." }
    }
    override suspend fun createTag(name: String): Long {
        val tag = Tag(nextTagId++, uniqueTagName(name))
        tags.value += tag
        return tag.id
    }
    override suspend fun renameTag(id: Long, name: String) {
        require(tags.value.any { it.id == id }) { "This tag no longer exists." }
        val clean = uniqueTagName(name, id)
        tags.value = tags.value.map { if (it.id == id) it.copy(name = clean) else it }
    }
    override suspend fun deleteTag(id: Long) {
        tags.value = tags.value.filterNot { it.id == id }
        tagLinks.value = tagLinks.value.mapValues { it.value - id }.filterValues { it.isNotEmpty() }
    }
    override suspend fun setTransactionTags(transactionId: Long, tagIds: Set<Long>) {
        require(rows.value.any { it.id == transactionId }) { "This transaction no longer exists." }
        require(tagIds.all { id -> tags.value.any { it.id == id } }) { "A chosen tag no longer exists. Choose again." }
        tagLinks.value = (tagLinks.value - transactionId).let { if (tagIds.isEmpty()) it else it + (transactionId to tagIds) }
    }
    override suspend fun changeTag(transactionIds: Collection<Long>, tagId: Long, attach: Boolean): Int {
        require(tags.value.any { it.id == tagId }) { "This tag no longer exists." }
        val ids = transactionIds.distinct()
        require(ids.all { id -> rows.value.any { it.id == id } }) { "A selected transaction no longer exists. Select again." }
        val changed = ids.filter { (tagId in tagLinks.value[it].orEmpty()) != attach }
        tagLinks.value = changed.fold(tagLinks.value) { links, id ->
            val next = if (attach) links[id].orEmpty() + tagId else links[id].orEmpty() - tagId
            if (next.isEmpty()) links - id else links + (id to next)
        }
        return changed.size
    }
    override fun observePurchaseRefunds() = refunds
    override fun observePurchaseShares() = shares
    override fun observeMissionExclusions() = exclusions
    override fun observePurchaseAnchors() = anchors
    override suspend fun <T> atomically(block: suspend () -> T): T {
        val beforeRows = rows.value
        val beforeRefunds = refunds.value
        val beforeShares = shares.value
        val beforeExclusions = exclusions.value
        val beforeAnchors = anchors.value
        val beforeTags = tags.value
        val beforeTagLinks = tagLinks.value
        val beforeNextId = nextId
        val beforeDebts = (debts as? DemoDebts)?.snapshot()
        try { return block() } catch (failure: Throwable) {
            rows.value = beforeRows
            refunds.value = beforeRefunds
            shares.value = beforeShares
            exclusions.value = beforeExclusions
            anchors.value = beforeAnchors
            tags.value = beforeTags
            tagLinks.value = beforeTagLinks
            nextId = beforeNextId
            if (beforeDebts != null) (debts as DemoDebts).restore(beforeDebts)
            throw failure
        }
    }
    override suspend fun linkPurchaseRefund(purchaseId: Long, refundTransactionId: Long, personalMinor: Long, friendMinor: Long) {
        val purchase = requireNotNull(byId(purchaseId)) { "Purchase no longer exists." }
        val receipt = requireNotNull(byId(refundTransactionId)) { "Refund no longer exists." }
        requireNoSharedPayment(purchaseId)
        require(purchase.currency == "PHP") { "Shared expenses and refunds are available for peso purchases only." }
        require(purchase.type == TransactionType.EXPENSE && purchase.status == TransactionStatus.CONFIRMED && receipt.type == TransactionType.INCOME && receipt.status == TransactionStatus.CONFIRMED && purchase.currency == receipt.currency) { "Choose a confirmed purchase and confirmed income." }
        require(personalMinor >= 0 && friendMinor >= 0 && personalMinor <= receipt.amountMinor && friendMinor == receipt.amountMinor - personalMinor) { "Allocate the full refund." }
        require(refunds.value.none { it.refundTransactionId == refundTransactionId } && debts?.observePayments()?.first().orEmpty().none { it.transactionId == refundTransactionId } && debts?.observeDebts()?.first().orEmpty().none { it.disbursementTransactionId == refundTransactionId }) { "That income is already linked." }
        val share = shares.value.firstOrNull { it.purchaseId == purchaseId }?.shareMinor ?: 0L
        val prior = refunds.value.filter { it.purchaseId == purchaseId }
        require(personalMinor <= prior.fold(purchase.amountMinor - share) { n, r -> n - r.personalMinor } && friendMinor <= prior.fold(share) { n, r -> n - r.friendMinor }) { "Refund exceeds the remaining share of this purchase." }
        refunds.value += PurchaseRefund(purchaseId, refundTransactionId, personalMinor, friendMinor)
    }
    override suspend fun unlinkPurchaseRefund(refundTransactionId: Long) {
        val refund = refunds.value.firstOrNull { it.refundTransactionId == refundTransactionId } ?: return
        val share = shares.value.firstOrNull { it.purchaseId == refund.purchaseId }
        require(refund.friendMinor == 0L || share == null || debts?.observePayments()?.first().orEmpty().none { it.debtId == share.debtId && byId(it.transactionId)?.type == TransactionType.EXPENSE }) { "Unlink return payments first." }
        refunds.value = refunds.value.filterNot { it.refundTransactionId == refundTransactionId }
    }
    override suspend fun sharePurchase(purchaseId: Long, debt: Debt): Long {
        debt.validate()
        val purchase = requireNotNull(byId(purchaseId)) { "Purchase no longer exists." }
        requireNoSharedPayment(purchaseId)
        require(purchase.currency == "PHP") { "Shared expenses and refunds are available for peso purchases only." }
        require(purchase.type == TransactionType.EXPENSE && purchase.status == TransactionStatus.CONFIRMED) { "Choose a confirmed purchase." }
        require(debt.id == 0L && debt.direction == DebtDirection.OWED_TO_ME && debt.kind == DebtKind.OPEN && debt.disbursementTransactionId == null && debt.paidBeforeMinor == 0L && debt.principalMinor == debt.totalPayableMinor && debt.feeMinor == 0L) { "Enter a new shared expense debt." }
        require(shares.value.none { it.purchaseId == purchaseId }) { "This purchase is already shared." }
        require(debt.principalMinor <= refunds.value.filter { it.purchaseId == purchaseId }.fold(purchase.amountMinor) { n, r -> n - r.personalMinor }) { "Share exceeds the remaining purchase." }
        val id = requireNotNull(debts) { "Sharing is unavailable." }.save(debt)
        shares.value += PurchaseShare(purchaseId, id, debt.principalMinor)
        return id
    }
    override suspend fun setMissionExcluded(todoId: Long, transactionId: Long, excluded: Boolean) {
        if (excluded) {
            require(byId(transactionId) != null && (planner == null || planner!!.observeTodos().first().any { it.id == todoId })) { "Mission or transaction no longer exists." }
            if (exclusions.value.none { it.todoId == todoId && it.transactionId == transactionId }) exclusions.value += MissionTransactionExclusion(todoId, transactionId)
        } else exclusions.value = exclusions.value.filterNot { it.todoId == todoId && it.transactionId == transactionId }
    }
    internal fun removeShare(debtId: Long) { shares.value = shares.value.filterNot { it.debtId == debtId } }
    internal fun isPurchaseAdjustment(id: Long) = shares.value.any { it.purchaseId == id } || refunds.value.any { it.purchaseId == id }
    private fun requireUnlinked(id: Long) { require(refunds.value.none { it.purchaseId == id || it.refundTransactionId == id } && shares.value.none { it.purchaseId == id }) { "Remove purchase refund and share links first." } }
    private suspend fun requireNoSharedPayment(id: Long) { require(debts?.observePayments()?.first().orEmpty().none { it.transactionId == id && shares.value.any { share -> share.debtId == it.debtId } }) { "Unlink this shared payment first." } }
    override fun observeAll() = rows
    override fun observeByStatus(status: TransactionStatus) = rows.map { it.filter { t -> t.status == status } }
    override fun observeConfirmedSince(since: Instant, limit: Int) = rows.map { values ->
        values.filter { it.status == TransactionStatus.CONFIRMED && it.occurredAt >= since }
            .sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.createdAt })
            .take(limit)
    }
    override suspend fun byId(id: Long) = rows.value.find { it.id == id }
    private val anchors = MutableStateFlow(mapOf<Long, Long>())
    override suspend fun splitGroup(id: Long): List<Transaction> {
        val anchor = anchors.value[id] ?: return listOfNotNull(byId(id))
        return rows.value.filter { anchors.value[it.id] == anchor }.sortedBy { if (it.id == anchor) -1L else it.id }
    }
    override suspend fun allocate(expected: List<Transaction>, lines: List<SplitLine>): List<Long> {
        val anchor = requireNotNull(expected.firstOrNull()) { "Nothing to split." }
        require(splitGroup(anchor.id) == expected) { "Transaction changed. Reopen it before splitting." }
        expected.forEach { row -> row.splitBlocker()?.let { throw IllegalArgumentException(it) } }
        splitLineError(expected.sumOf { it.amountMinor }, lines, if (expected.size > 1) 1 else 2)?.let { throw IllegalArgumentException(it) }
        val kept = lines.mapNotNull { it.rowId }
        require(lines.first().rowId == anchor.id && kept.distinct().size == kept.size && kept.all { id -> expected.any { it.id == id } }) {
            "Reopen the whole purchase before splitting it."
        }
        expected.forEach { requireUnlinked(it.id) }
        require(bills?.observePayments()?.first().orEmpty().none { p -> expected.any { it.id == p.transactionId } } &&
            debts?.observePayments()?.first().orEmpty().none { p -> expected.any { it.id == p.transactionId } } &&
            debts?.observeDebts()?.first().orEmpty().none { d -> expected.any { it.id == d.disbursementTransactionId } }) {
            "Linked bill or debt transactions cannot be split."
        }
        val removed = expected.filter { it.id !in kept }.map { it.id }.toSet()
        val edited = lines.mapNotNull { line -> expected.find { it.id == line.rowId }?.let { row ->
            row.id to row.copy(amountMinor = line.amountMinor, category = line.category, categoryId = line.categoryId, note = line.note)
        } }.toMap()
        val added = mutableListOf<Transaction>()
        val ids = lines.map { line ->
            line.rowId ?: run {
                val id = maxOf(nextId, (rows.value.maxOfOrNull { it.id } ?: 0) + 1)
                nextId = id + 1
                added += anchor.copy(id = id, amountMinor = line.amountMinor, category = line.category, categoryId = line.categoryId, note = line.note,
                    captureId = null, identifiers = null, sourceApp = null, fromApp = null, toApp = null, createdAt = Clock.System.now())
                id
            }
        }
        rows.value = rows.value.filterNot { it.id in removed }.map { edited[it.id] ?: it } + added
        tagLinks.value -= removed
        anchors.value = anchors.value.filterValues { it != anchor.id } + if (ids.size > 1) ids.associateWith { anchor.id } else emptyMap()
        return ids
    }
    override suspend fun resolveDuplicates(keepId: Long, candidateIds: Set<Long>): Long {
        val kept = requireNotNull(byId(keepId)) { "This group changed. Reopen it and choose again." }
        val group = duplicateGroup(kept, rows.value)
        if (group.size == 1 && kept.status == TransactionStatus.CONFIRMED && candidateIds.filter { it != keepId }.none { byId(it) != null }) return keepId
        require(keepId in candidateIds && group.map { it.id }.toSet() == candidateIds && group.requiresDuplicateResolution()) {
            "This group changed. Reopen it and choose again."
        }
        rows.value = rows.value.filterNot { it.id in candidateIds } + kept.copy(status = TransactionStatus.CONFIRMED,
            identifiers = group.flatMap { it.identifiers.orEmpty() }.distinct().takeIf { it.isNotEmpty() })
        // Tags on the discarded copies move to the kept one, as in the database.
        val merged = candidateIds.flatMap { tagLinks.value[it].orEmpty() }.toSet()
        tagLinks.value = (tagLinks.value - candidateIds).let { if (merged.isEmpty()) it else it + (keepId to merged) }
        return keepId
    }
    override suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit): Int {
        onProgress(0)
        val known = rows.value.map { it.copy(id = 0, captureId = null, status = TransactionStatus.NEEDS_REVIEW) }.toMutableSet()
        val legacy = known.map { it.copy(identifiers = null) }.toMutableSet()
        val added = transactions.map { it.copy(id = 0, captureId = null, status = TransactionStatus.NEEDS_REVIEW) }.filter {
            val fresh = if (it.identifiers.duplicateReferences().isEmpty()) legacy.add(it.copy(identifiers = null)) else known.add(it)
            known.add(it); legacy.add(it.copy(identifiers = null)); fresh
        }
        added.forEach { upsert(it) }
        transactions.indices.forEach { onProgress(it + 1) }
        return added.size
    }
    // Demo mode disables import, so imported tags are not kept here.
    override suspend fun importBatch(rows: List<Transaction>, enrich: Map<Long, List<ph.notifly.domain.model.NotificationIdentifier>>, tags: List<List<String>>, onProgress: suspend (Int) -> Unit) =
        ph.notifly.domain.repository.ImportOutcome(0, importTransactions(rows, onProgress), 0)
    override suspend fun upsert(transaction: Transaction): Long {
        require(transaction.accountId > 0 && transaction.amountMinor > 0 && transaction.title.isNotBlank() && Currencies.isSupported(transaction.currency))
        require(transaction.type != TransactionType.TRANSFER || (transaction.toAccountId != null && transaction.toAccountId != transaction.accountId))
        require(transaction.feeMinor >= 0 && transaction.amountMinor <= Long.MAX_VALUE - transaction.feeMinor)
        require(transaction.type == TransactionType.TRANSFER || transaction.feeMinor == 0L)
        val previous = byId(transaction.id)
        val inSplit = previous != null && anchors.value[previous.id] != null
        if (inSplit) {
            require(previous!!.amountMinor == transaction.amountMinor && previous.type == transaction.type && previous.currency == transaction.currency) {
                "Change the amounts of a split purchase with Edit split."
            }
            require(transaction.toAccountId == null) { "A split purchase can't be turned into a transfer." }
        }
        if (previous != null && (previous.type != transaction.type || previous.status != transaction.status || previous.amountMinor != transaction.amountMinor || previous.currency != transaction.currency)) {
            requireUnlinked(transaction.id)
            requireNoSharedPayment(transaction.id)
        }
        require(previous?.status != TransactionStatus.DUPLICATE || transaction.status == TransactionStatus.DUPLICATE) {
            "Choose which duplicate transaction to keep before confirming."
        }
        require(previous == null || previous.status == TransactionStatus.CONFIRMED || transaction.status != TransactionStatus.CONFIRMED ||
            !duplicateGroup(previous, rows.value).requiresDuplicateResolution()) { "Choose which duplicate transaction to keep before confirming." }
        val id = transaction.id.takeIf { it != 0L } ?: nextId++
        val matching = transaction.id == 0L && rows.value.any { transaction.hasDuplicateReference(it) }
        val status = if (matching) TransactionStatus.DUPLICATE
            else if (transaction.type == TransactionType.TRANSFER && transaction.status != TransactionStatus.DUPLICATE) TransactionStatus.CONFIRMED else transaction.status
        val saved = transaction.copy(id = id, status = status)
        // Every line of a split purchase shares one status, date, account, title and mission tag.
        val siblings = if (inSplit) splitGroup(id).map { it.id }.filter { it != id }.toSet() else emptySet()
        rows.value = (rows.value.filterNot { it.id == id }.map { row ->
            if (row.id in siblings) row.copy(status = saved.status, occurredAt = saved.occurredAt, accountId = saved.accountId, title = saved.title, todoId = saved.todoId) else row
        } + saved).sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.createdAt })
        return id
    }
    override suspend fun delete(id: Long) {
        val ids = splitGroup(id).map { it.id }.toSet().ifEmpty { setOf(id) }
        ids.forEach { requireUnlinked(it); requireNoSharedPayment(it) }
        rows.value = rows.value.filterNot { it.id in ids }
        exclusions.value = exclusions.value.filterNot { it.transactionId in ids }
        tagLinks.value -= ids
        anchors.value = anchors.value.filterKeys { it !in ids }
    }
    override suspend fun deleteRecoverably(expected: List<Transaction>): suspend () -> Unit {
        val picked = expected.distinctBy { it.id }
        require(picked.all { it.id > 0 && rows.value.find { row -> row.id == it.id } == it }) {
            "The selection changed. Select the transactions again."
        }
        // Deleting one line of a split purchase deletes them all; Undo restores the whole purchase.
        val selected = picked.flatMap { splitGroup(it.id) }.distinctBy { it.id }
        val ids = selected.map { it.id }.toSet()
        val removedAnchors = anchors.value.filterKeys { it in ids }
        ids.forEach { requireUnlinked(it); requireNoSharedPayment(it) }
        val removedExclusions = exclusions.value.filter { it.transactionId in ids }
        exclusions.value = exclusions.value.filterNot { it.transactionId in ids }
        val removedTags = tagLinks.value.filterKeys { it in ids }
        tagLinks.value -= ids
        val groups = selected.associate { it.id to duplicateGroup(it, rows.value) }
        rows.value = rows.value.filterNot { it.id in ids }
        anchors.value = anchors.value.filterKeys { it !in ids }
        var restored = false
        return {
            require(!restored) { "These transactions have already been restored." }
            val current = rows.value
            require(current.none { it.id in ids } && selected.all {
                duplicateGroup(it, current + selected) == groups[it.id]
            }) { "Couldn't restore transactions because related data changed. Review the transactions and try again." }
            rows.value = (current + selected).sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.createdAt })
            exclusions.value += removedExclusions
            // A tag deleted meanwhile stays deleted.
            tagLinks.value += removedTags.mapValues { (_, ids) -> ids.filterTo(HashSet()) { id -> tags.value.any { it.id == id } } }.filterValues { it.isNotEmpty() }
            anchors.value += removedAnchors
            restored = true
        }
    }
    override fun observeConfirmedNetMinor() = rows.map { list ->
        list.filter { it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" }.sumOf {
            when (it.type) { TransactionType.INCOME -> it.amountMinor; TransactionType.EXPENSE -> -it.amountMinor; TransactionType.TRANSFER -> -it.feeMinor }
        }
    }
}

class DemoAllowList : AllowListRepository {
    private val rows = MutableStateFlow(listOf(
        AllowedApp(GCASH, "GCash", "Wallet", true, finance = true),
        AllowedApp(MAYA, "Maya", "Wallet", true, finance = true),
        AllowedApp("com.bpi.ng.app", "BPI Mobile", "Bank", false),
    ))
    override fun observeAll() = rows
    override suspend fun isAllowed(packageName: String) = rows.value.any { it.packageName == packageName && it.listening }
    override suspend fun setListening(packageName: String, listening: Boolean) {
        rows.value = rows.value.map { if (it.packageName == packageName) it.copy(listening = listening) else it }
    }
    override suspend fun setFinance(packageName: String, finance: Boolean) {
        rows.value = rows.value.map { if (it.packageName == packageName) it.copy(finance = finance) else it }
    }
    override suspend fun setCategory(packageName: String, categoryId: Long?) {
        rows.value = rows.value.map { if (it.packageName == packageName && it.listening && !it.finance) it.copy(categoryId = categoryId) else it }
    }
    override suspend fun incrementCapturedCount(packageName: String) {
        rows.value = rows.value.map { if (it.packageName == packageName) it.copy(capturedCount = it.capturedCount + 1) else it }
    }
    override suspend fun blockedSenderLabels(packageName: String) = rows.value.firstOrNull { it.packageName == packageName }?.blockedSenderLabels.orEmpty()
    override suspend fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, blockedSenderLabels: List<String>) {
        rows.value = rows.value.map { if (it.packageName == packageName) it.copy(
            unverifiedMessagingSource = unverifiedSource,
            blockedSenderLabels = blockedSenderLabels.map(String::trim).filter(String::isNotBlank).distinctBy { it.lowercase() },
        ) else it }
    }
}

class DemoCaptures : CaptureRepository {
    private val receipts = mutableSetOf<String>()
    private val transactions = DemoTransactions()
    override suspend fun recordDraft(capture: RawCapture, draft: CapturedDraft): Long = record(capture)
    override suspend fun recordBill(capture: RawCapture, bill: Bill): Long = record(capture)
    override suspend fun recordStatement(capture: RawCapture, draft: StatementDraft): Long = record(capture)
    override suspend fun recordParsed(capture: RawCapture, transaction: Transaction): Long {
        val id = record(capture)
        if (id == -1L) return id
        transactions.upsert(transaction.copy(captureId = id))
        return id
    }
    private val rows = MutableStateFlow(listOf(
        RawCapture(1, "GCash", Clock.System.now(), "You received PHP 480.00 from ACME CORP.", CaptureResult.PARSED, "PHP 480.00", "received", "Matched an amount and an income keyword. Still requires your confirmation."),
        RawCapture(2, "Maya", Clock.System.now(), "PHP 500.00 hold placed by SHELL.", CaptureResult.NEEDS_REVIEW, "PHP 500.00", "hold", "Possible pre-authorisation. Check the final amount before confirming."),
        RawCapture(3, "GCash", Clock.System.now(), "Your balance is PHP 9120.40.", CaptureResult.UNRECOGNIZED, reason = "Balance notice without a transaction verb. No transaction created."),
    ))
    override fun observeLog(filter: CaptureResult?) = rows.map { list ->
        list.filter { filter == null || it.result == filter }.sortedByDescending { it.capturedAt }
    }
    override suspend fun hasReceipt(fingerprint: String) = fingerprint in receipts
    override suspend fun releaseUnusedReceipt(fingerprint: String, amountMinor: Long?, sourceApp: String?) = Unit
    override suspend fun record(capture: RawCapture): Long {
        capture.fingerprint?.let { if (!receipts.add(it)) return -1L }
        val id = (rows.value.maxOfOrNull { it.id } ?: 0) + 1
        rows.value = rows.value + capture.copy(id = id)
        return id
    }
    override suspend fun clearLog() { rows.value = emptyList() }
    override suspend fun redactBodies() { rows.value = rows.value.map { it.copy(body = null) } }
    override suspend fun purgeExpired() { rows.value = rows.value.filter { it.capturedAt >= Clock.System.now() - RawCapture.DEFAULT_RETENTION_DAYS.days } }
}

class DemoLedger(private val transactions: TransactionRepository, private val bills: DemoBills = DemoBills(),
    private val statements: DemoCardStatements? = null) : LedgerRepository {
    private val accounts = MutableStateFlow(listOf(
        Account(1, "GCash wallet", AccountType.WALLET, linkedApps = setOf(GCASH)),
        Account(2, "Maya wallet", AccountType.WALLET, linkedApps = setOf(MAYA)),
        Account(3, "Everyday rewards credit card", AccountType.CARD, cardType = "Visa", balanceMinor = 1750000, creditLimitMinor = 5000000,
            statementDate = DEMO_STATEMENT_DAY, dueDate = DEMO_DUE_DAY),
        Account(4, "Emergency savings", AccountType.BANK, balanceMinor = 2500000, excludedFromBalance = true),
        Account(DEMO_DOLLAR_ID, "Dollar savings", AccountType.BANK, currency = "USD")))
    private val categories = MutableStateFlow((DEFAULT_EXPENSE_CATEGORIES.map { it to TransactionType.EXPENSE } +
        (DEFAULT_INCOME_CATEGORIES + "Income").map { it to TransactionType.INCOME }).mapIndexed { i, (name, type) -> Category(i + 1L, name, type) }
        .let { it + Category(it.size + 1L, DEMO_FEE_CATEGORY, TransactionType.EXPENSE, countsAsFees = true) })
    private val budgetGroups = MutableStateFlow(emptyList<BudgetGroup>())
    private val financialConfiguration = MutableStateFlow(FinancialConfiguration())
    private val drafts = MutableStateFlow(listOf(CapturedDraft(1, title = "Purchase awaiting account assignment",
        amountMinor = 12500, type = TransactionType.EXPENSE, inbound = false, occurredAt = Clock.System.now(), sourceApp = MAYA)))
    override suspend fun initialize() = Unit
    override fun observeAccounts() = accounts
    override fun observeCategories() = categories
    override fun observeBudgetGroups() = budgetGroups
    override fun observeFinancialConfiguration() = financialConfiguration
    override fun observeDrafts() = drafts
    override suspend fun saveAccount(account: Account): Long {
        account.validate()
        val old = accounts.value.find { it.id == account.id }
        require(old == null || (old.type == AccountType.CARD) == (account.type == AccountType.CARD) ||
            transactions.observeAll().first().none { it.accountId == account.id || it.toAccountId == account.id })
        require(old?.type != AccountType.CARD || account.type == AccountType.CARD || statements?.hasStatements(account.id) != true) {
            "Statements are saved for this card. Delete them before changing its type."
        }
        require(old == null || old.currency == account.currency ||
            (transactions.observeAll().first().none { it.accountId == account.id || it.toAccountId == account.id } &&
                bills.observeBills().first().none { it.accountId == account.id } &&
                drafts.value.none { it.accountId == account.id || it.toAccountId == account.id })) {
            "Currency can't change once the account has transactions or is used by bills, goals or plans." }
        require(accounts.value.none { it.id != account.id && it.name.equals(account.name, true) })
        val id = account.id.takeIf { it > 0 } ?: (accounts.value.maxOfOrNull { it.id } ?: 0) + 1
        accounts.value = accounts.value.filterNot { it.id == id }.map { it.copy(primaryApps = it.primaryApps - account.primaryApps) } + account.copy(id = id)
        return id
    }
    override suspend fun deleteAccount(id: Long) {
        require(transactions.observeAll().first().none { it.accountId == id || it.toAccountId == id })
        statements?.deleteForCard(id)
        accounts.value = accounts.value.filterNot { it.id == id }
    }
    override suspend fun saveCategory(category: Category): Long {
        require(category.name.isNotBlank() && category.type != TransactionType.TRANSFER)
        require(!category.countsAsFees || category.type == TransactionType.EXPENSE) { "Only an expense category can count as fees." }
        val old = categories.value.find { it.id == category.id }
        require(old?.name != "Other" || (category.name == "Other" && !category.archived))
        val name = category.name.trim()
        require(categories.value.none { it.id != category.id && it.type == category.type && it.name.equals(name, true) }) {
            "A ${category.type.name.lowercase()} category with that name already exists. Choose another name."
        }
        val id = category.id.takeIf { it > 0 } ?: (categories.value.maxOfOrNull { it.id } ?: 0) + 1
        category.parentId?.let { parentId ->
            val parent = categories.value.find { it.id == parentId }
            require(parent != null && parent.id != id && parent.type == category.type && parent.parentId == null) {
                "Choose a top-level ${category.type.name.lowercase()} category as the parent."
            }
            require(categories.value.none { it.parentId == id }) { "A category with sub-categories can't become a sub-category." }
        }
        categories.value = categories.value.filterNot { it.id == id } +
            category.copy(id = id, name = name, budgetMinor = category.budgetMinor.takeIf { category.parentId == null },
                rollover = old?.rollover ?: Rollover()).carryOnlyWithLimit()
        if (category.parentId != null) budgetGroups.value = budgetGroups.value.map { it.copy(categoryIds = it.categoryIds - id) }
        transactions.observeAll().first().filter { it.categoryId == id || (it.categoryId == null && it.category.equals(old?.name, true) && it.type == category.type) }
            .forEach { transactions.upsert(it.copy(categoryId = id, category = name)) }
        if (old != null && old.type == TransactionType.EXPENSE && old.name != name) bills.moveCategory(old.name, name)
        return id
    }
    override suspend fun categoryUsage(id: Long): LedgerRepository.CategoryUsage {
        val source = categories.value.find { it.id == id } ?: error("Category no longer exists.")
        val rows = transactions.observeAll().first()
        return LedgerRepository.CategoryUsage(rows.count { it.type == source.type &&
            (it.categoryId == id || (it.categoryId == null && it.category.equals(source.name, true))) },
            if (source.type == TransactionType.EXPENSE) bills.observeBills().first().count { it.category.equals(source.name, true) } else 0)
    }
    override suspend fun deleteCategory(id: Long, destinationId: Long?) {
        val source = categories.value.find { it.id == id } ?: error("Category no longer exists.")
        require(source.name != "Other") { "Keep Other available." }
        val usage = categoryUsage(id)
        val destination = destinationId?.let { target -> categories.value.find { it.id == target } }
        if (destinationId != null) require(destination != null && destination.id != source.id &&
            destination.type == source.type && !destination.archived) { "Choose an active category of the same type." }
        if (usage.transactions + usage.bills > 0) {
            requireNotNull(destination) { "Choose a category to move these records to." }
            require(destination.id != source.id && destination.type == source.type && !destination.archived) {
                "Choose an active category of the same type."
            }
            transactions.observeAll().first().filter { it.type == source.type &&
                (it.categoryId == id || (it.categoryId == null && it.category.equals(source.name, true))) }
                .forEach { transactions.upsert(it.copy(categoryId = destination.id, category = destination.name)) }
            if (source.type == TransactionType.EXPENSE) bills.moveCategory(source.name, destination.name)
        }
        categories.value = categories.value.filterNot { it.id == id }.map { if (it.parentId == id) it.copy(parentId = null) else it }
        budgetGroups.value = budgetGroups.value.map { it.copy(categoryIds = it.categoryIds - id) }
    }
    override suspend fun saveBudgetGroup(group: BudgetGroup): Long {
        group.validate()
        budgetGroups.value = budgetGroups.value.filterNot { it.id == group.id } + group.copy(id = group.id.takeIf { it > 0 } ?: ((budgetGroups.value.maxOfOrNull { it.id } ?: 0) + 1))
        return budgetGroups.value.last().id
    }
    override suspend fun saveFinancialConfiguration(config: FinancialConfiguration) { config.validate(); financialConfiguration.value = config }
    override suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
                                        rollovers: Map<Long, Rollover>) {
        val memberships = groups.flatMap { it.categoryIds }
        require(memberships.distinct().size == memberships.size) { "A category can belong to one budget group." }
        groups.forEach(BudgetGroup::validate)
        val nextCategories = categories.value.map { category ->
            if (groups.any { category.id in it.categoryIds }) category.copy(budgetMinor = null).carryOnlyWithLimit()
            else category.copy(budgetMinor = if (category.id in budgets) budgets[category.id] else category.budgetMinor,
                rollover = rollovers[category.id] ?: category.rollover).carryOnlyWithLimit()
        }
        config.validate()
        var allocation = nextCategories.filter { it.type == TransactionType.EXPENSE && it.id !in memberships }
            .sumOf { it.budgetMinor ?: 0L }
        groups.forEach { group ->
            val limit = group.limit(config.plannedIncomeMinor) ?: error("Set planned income before using percentage budget groups.")
            require(allocation <= Long.MAX_VALUE - limit) { "Budget allocations are too large." }
            allocation += limit
        }
        require(config.monthlyCapMinor == null || allocation <= config.monthlyCapMinor) {
            "Groups and category budgets add up to more than the allocation cap. Raise it or lower an allocation."
        }
        var nextId = maxOf(budgetGroups.value.maxOfOrNull { it.id } ?: 0L, groups.maxOfOrNull { it.id } ?: 0L)
        val nextGroups = groups.map { group -> group.copy(id = group.id.takeIf { it > 0 } ?: ++nextId) }
        categories.value = nextCategories
        budgetGroups.value = nextGroups
        financialConfiguration.value = if (config.monthlyCapMinor == null) config.copy(capRollover = Rollover()) else config
    }
    override suspend fun deleteDraft(id: Long) { drafts.value = drafts.value.filterNot { it.id == id } }
    override suspend fun restoreDraft(draft: CapturedDraft) { drafts.value = drafts.value.filterNot { it.id == draft.id } + draft }
    override suspend fun confirmDraft(id: Long, transaction: Transaction): Long {
        val draft = requireNotNull(drafts.value.find { it.id == id })
        val saved = transactions.upsert(transaction.copy(identifiers = transaction.identifiers ?: draft.identifiers))
        deleteDraft(id); return saved
    }
}

/**
 * Isolated demo bills, relative to today so every bucket has something in it: upcoming, overdue, paid,
 * and one detected bill awaiting review. [rows] supplies the transaction the paid bill is linked to.
 */
class DemoBills(rows: List<Transaction> = emptyList()) : BillRepository {
    private val now = Clock.System.now()
    private val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
    /** Builds a demo bill from whole pesos and a signed day offset relative to the demo's initial local date. */
    private fun bill(id: Long, name: String, pesos: Long, inDays: Int, repeat: BillRepeat, accountId: Long = 1,
                     status: TransactionStatus = TransactionStatus.CONFIRMED, detected: Boolean = false, settled: Int = 0) =
        Bill(id, name, pesos * 100, accountId = accountId, startsOn = today.plus(inDays, DateTimeUnit.DAY), repeat = repeat,
            settled = settled, status = status, detected = detected, sourceApp = if (detected) GCASH else null, createdAt = now)
    private val paidTransaction = rows.firstOrNull { it.type == TransactionType.EXPENSE && it.status == TransactionStatus.CONFIRMED }
    private val bills = MutableStateFlow(listOfNotNull(
        bill(1, "Meralco", 2410, 3, BillRepeat.MONTHLY),
        bill(2, "Maynilad", 680, 9, BillRepeat.MONTHLY, accountId = 2),
        bill(3, "Netflix", 549, 18, BillRepeat.MONTHLY),
        bill(4, "PhilHealth", 1200, 60, BillRepeat.YEARLY),
        bill(5, "Globe Postpaid", 1499, 12, BillRepeat.ONCE, status = TransactionStatus.NEEDS_REVIEW, detected = true),
        bill(6, "Converge Fiber", 1699, -2, BillRepeat.MONTHLY),
        paidTransaction?.let {
            bill(7, "Smart Postpaid", 0, 0, BillRepeat.MONTHLY, settled = 1).copy(amountMinor = it.amountMinor,
                startsOn = it.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
        },
    ))
    private val payments = MutableStateFlow(listOfNotNull(paidTransaction?.let {
        BillPayment(1, 7, it.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date, it.id, it.occurredAt)
    }))
    private var nextBillId = 8L
    private var nextPaymentId = 2L
    override fun observeBills() = bills
    internal suspend fun moveCategory(source: String, destination: String) {
        bills.value = bills.value.map { if (it.category.equals(source, true)) it.copy(category = destination) else it }
    }
    override fun observePayments() = payments
    override suspend fun byId(id: Long) = bills.value.find { it.id == id }
    override suspend fun save(bill: Bill): Long {
        bill.validate()
        val id = bill.id.takeIf { it > 0 } ?: nextBillId++
        val previous = byId(id)
        val changed = previous != null && previous.scheduleDiffers(bill)
        if (previous != null) requireScheduleAfterHistory(previous, bill, payments.value.filter { it.billId == id }.maxOfOrNull { it.dueOn })
        val saved = bill.copy(id = id, settled = if (changed) {
            val days = payments.value.filter { it.billId == id }.map { it.dueOn }.toSet()
            if (bill.repeat == BillRepeat.ONCE) if (bill.startsOn in days) 1 else 0
            else generateSequence(0) { it + 1 }.takeWhile { bill.occurrence(it) in days }.count()
        } else bill.settled)
        bills.value = bills.value.filterNot { it.id == id } + saved
        return id
    }
    override suspend fun delete(id: Long) {
        bills.value = bills.value.filterNot { it.id == id }
        payments.value = payments.value.filterNot { it.billId == id }
    }
    override suspend fun confirm(id: Long) {
        val draft = byId(id) ?: return
        val existing = bills.value.find { it.id != id && it.status == TransactionStatus.CONFIRMED && draft.sourceApp != null &&
            it.sourceApp == draft.sourceApp && it.name.equals(draft.name, ignoreCase = true) }
        if (existing == null) save(draft.copy(status = TransactionStatus.CONFIRMED))
        else { save(existing.copy(amountMinor = draft.amountMinor, remindedFor = null)); delete(id) }
    }
    /** Returns false for a matching app (including null), case-insensitive name, and start date; otherwise saves with a new ID. */
    override suspend fun recordDetected(bill: Bill): Boolean {
        if (bills.value.any { it.sourceApp == bill.sourceApp && it.name.equals(bill.name, true) && it.startsOn == bill.startsOn }) return false
        if (bill.sourceApp != null && bills.value.any { it.replacedByDebtId != null && it.sourceApp == bill.sourceApp && it.name.equals(bill.name, true) }) return false
        save(bill.copy(id = 0)); return true
    }
    override suspend fun markReplaced(id: Long, debtId: Long) {
        val bill = byId(id)
        require(bill != null && bill.status == TransactionStatus.CONFIRMED && bill.replacedByDebtId == null) { "This bill changed. Open it again and retry." }
        save(bill.copy(replacedByDebtId = debtId))
    }
    /** Records an available scheduled occurrence and recomputes the contiguous settled count. */
    override suspend fun settle(billId: Long, dueOn: LocalDate, transactionId: Long?): Long {
        val bill = byId(billId) ?: return -1
        val paymentDays = payments.value.filter { it.billId == billId }.map { it.dueOn }.toSet()
        val occurrenceExists = if (bill.repeat == BillRepeat.ONCE) bill.startsOn == dueOn else
            generateSequence(bill.settled) { it + 1 }.takeWhile { bill.occurrence(it) <= dueOn }.any { bill.occurrence(it) == dueOn }
        if (!occurrenceExists || dueOn in paymentDays) return -1
        val id = nextPaymentId++
        payments.value = payments.value + BillPayment(id, billId, dueOn, transactionId, Clock.System.now())
        val recorded = paymentDays + dueOn
        val settled = if (bill.repeat == BillRepeat.ONCE) if (bill.startsOn in recorded) 1 else 0
            else generateSequence(0) { it + 1 }.takeWhile { bill.occurrence(it) in recorded }.count()
        save(bill.copy(settled = settled))
        return id
    }
    /** Removes the demo payment or skip and decrements the settled count, clamped at zero; missing payments do nothing. */
    override suspend fun unsettle(paymentId: Long) {
        val payment = payments.value.find { it.id == paymentId } ?: return
        payments.value = payments.value.filterNot { it.id == paymentId }
        byId(payment.billId)?.let { save(it.copy(settled = maxOf(0, it.settled - 1))) }
    }
    override suspend fun markReminded(id: Long, due: LocalDate) { byId(id)?.let { save(it.copy(remindedFor = due)) } }
}

/**
 * Isolated demo debts relative to today: an installment loan due soon with a payment still in review,
 * an overdue salary loan, a family IOU, money lent out, and one paid off. [rows] supplies linked transactions.
 */
class DemoDebts(private val rows: List<Transaction> = emptyList()) : DebtRepository {
    internal data class Snapshot(val debts: List<Debt>, val payments: List<DebtPayment>, val nextDebtId: Long, val nextPaymentId: Long)
    internal fun snapshot() = Snapshot(debts.value, payments.value, nextDebtId, nextPaymentId)
    internal fun restore(snapshot: Snapshot) { debts.value = snapshot.debts; payments.value = snapshot.payments; nextDebtId = snapshot.nextDebtId; nextPaymentId = snapshot.nextPaymentId }
    internal var transactions: DemoTransactions? = null
    private suspend fun transaction(id: Long) = transactions?.byId(id) ?: rows.find { it.id == id }
    private suspend fun share(id: Long) = transactions?.observePurchaseShares()?.first().orEmpty().firstOrNull { it.debtId == id }
    private suspend fun balance(share: PurchaseShare): Long {
        var remaining = share.shareMinor - transactions?.observePurchaseRefunds()?.first().orEmpty().filter { it.purchaseId == share.purchaseId }.sumOf { it.friendMinor }
        payments.value.filter { it.debtId == share.debtId }.forEach { payment ->
            val row = transaction(payment.transactionId)
            if (row?.status == TransactionStatus.CONFIRMED) {
                val amount = minOf(payment.creditedMinor ?: row.amountMinor, row.amountMinor)
                remaining += if (row.type == TransactionType.EXPENSE) amount else -amount
            }
        }
        return remaining
    }
    private val now = Clock.System.now()
    private val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
    private fun row(title: String, status: TransactionStatus = TransactionStatus.CONFIRMED) = rows.find { it.title == title && it.status == status }?.id
    private fun months(n: Int, days: Int) = today.plus(n, DateTimeUnit.MONTH).plus(days, DateTimeUnit.DAY)
    private val debts = MutableStateFlow(listOf(
        Debt(1, "SLoan", "Shopee SLoan", DebtDirection.I_OWE, DebtKind.INSTALLMENT, 1_800_000, 2_220_000, paidBeforeMinor = 740_000,
            installmentMinor = 185_000, installmentCount = 12, repeat = BillRepeat.MONTHLY, firstDueOn = months(-5, 4),
            disbursementTransactionId = row(DEMO_LOAN_IN), createdAt = now),
        Debt(2, "BPI Salary Loan", "BPI", DebtDirection.I_OWE, DebtKind.INSTALLMENT, 5_000_000, 6_240_000, paidBeforeMinor = 520_000,
            installmentMinor = 260_000, installmentCount = 24, repeat = BillRepeat.MONTHLY, firstDueOn = months(-2, -3), createdAt = now),
        Debt(3, "Mama", "Mama", DebtDirection.I_OWE, DebtKind.OPEN, 500_000, 500_000, createdAt = now),
        Debt(4, "Jun", "Jun", DebtDirection.OWED_TO_ME, DebtKind.OPEN, 350_000, 350_000, disbursementTransactionId = row(DEMO_LENT), createdAt = now),
        Debt(5, "Home Credit phone", "Home Credit", DebtDirection.I_OWE, DebtKind.INSTALLMENT, 800_000, 900_000, paidBeforeMinor = 900_000,
            installmentMinor = 150_000, installmentCount = 6, repeat = BillRepeat.MONTHLY, firstDueOn = months(-8, 0), createdAt = now),
    ))
    private val payments = MutableStateFlow(listOfNotNull(
        row(DEMO_LOAN_PAYMENT)?.let { DebtPayment(1, 1, it, now) },
        row(DEMO_LOAN_PAYMENT, TransactionStatus.NEEDS_REVIEW)?.let { DebtPayment(2, 1, it, now) },
        row(DEMO_FAMILY_PAYMENT)?.let { DebtPayment(3, 3, it, now) },
    ))
    private var nextDebtId = 6L
    private var nextPaymentId = 4L
    private fun tied(transactionId: Long, excludingDebt: Long = 0) =
        payments.value.any { it.transactionId == transactionId } || debts.value.any { it.id != excludingDebt && it.disbursementTransactionId == transactionId }
    override fun observeDebts() = debts
    override fun observePayments() = payments
    override suspend fun byId(id: Long) = debts.value.find { it.id == id }
    override suspend fun save(debt: Debt): Long {
        debt.validate()
        val previous = byId(debt.id)
        if (previous != null && share(debt.id) != null) require(previous.copy(name = debt.name, counterparty = debt.counterparty, note = debt.note, remindedFor = debt.remindedFor) == debt) { "Shared purchase amounts cannot be edited here." }
        val id = debt.id.takeIf { it > 0 } ?: nextDebtId++
        debt.disbursementTransactionId?.let { require(!tied(it, id)) { "That transaction is already tied to a debt." } }
        require(debt.cardAccountId == null || payments.value.none { it.debtId == id }) { "Unlink this debt's payments before billing it to a card." }
        debts.value = debts.value.filterNot { it.id == id } + debt.copy(id = id)
        return id
    }
    override suspend fun delete(id: Long) {
        val share = share(id)
        if (share != null) {
            require(payments.value.none { it.debtId == id } && transactions?.observePurchaseRefunds()?.first().orEmpty().filter { it.purchaseId == share.purchaseId }.all { it.friendMinor == 0L }) { "Unlink the shared payments and friend refunds first." }
            transactions?.removeShare(id)
        }
        debts.value = debts.value.filterNot { it.id == id }
        payments.value = payments.value.filterNot { it.debtId == id }
    }
    override suspend fun link(debtId: Long, transactionId: Long, creditedMinor: Long?): Long {
        val debt = requireNotNull(byId(debtId)) { "That debt no longer exists." }
        val row = transaction(transactionId)
        require(debt.cardAccountId == null) { "This plan is billed to a card. Pay the card instead of linking payments." }
        require(!tied(transactionId) && (transactions == null || row?.type == debt.direction.paymentType) && transactions?.observePurchaseRefunds()?.first().orEmpty().none { it.refundTransactionId == transactionId }) { "That transaction is already tied to a debt or has the wrong type." }
        val amount = row?.amountMinor
        require(creditedMinor == null || (creditedMinor > 0 && (amount == null || creditedMinor <= amount))) {
            "Enter an amount above zero, up to the transaction amount." }
        share(debtId)?.let { shared ->
            val purchase = requireNotNull(transaction(shared.purchaseId))
            val payment = requireNotNull(row) { "That transaction no longer exists." }
            require(payment.status == TransactionStatus.CONFIRMED && payment.currency == purchase.currency && (creditedMinor ?: payment.amountMinor) <= balance(shared)) { "Payment exceeds the remaining shared amount or is not confirmed." }
        }
        val id = nextPaymentId++
        payments.value = payments.value + DebtPayment(id, debtId, transactionId, Clock.System.now(), creditedMinor?.takeIf { it != amount })
        return id
    }
    override suspend fun setCredit(transactionId: Long, creditedMinor: Long?) {
        require(payments.value.any { it.transactionId == transactionId }) { "That payment is no longer linked." }
        require(share(payments.value.first { it.transactionId == transactionId }.debtId) == null) { "Unlink and relink shared payments to change their amount." }
        val amount = transaction(transactionId)?.amountMinor
        require(creditedMinor == null || (creditedMinor > 0 && (amount == null || creditedMinor <= amount))) {
            "Enter an amount above zero, up to the transaction amount." }
        payments.value = payments.value.map {
            if (it.transactionId == transactionId) it.copy(creditedMinor = creditedMinor?.takeIf { c -> c != amount }) else it
        }
    }
    override suspend fun linkSharedReturn(debtId: Long, transactionId: Long, creditedMinor: Long?): Long {
        val shared = requireNotNull(share(debtId)) { "This is not a shared purchase." }
        val row = requireNotNull(transaction(transactionId)) { "Transaction no longer exists." }
        val purchase = requireNotNull(transaction(shared.purchaseId)) { "Purchase no longer exists." }
        require(transactions?.isPurchaseAdjustment(transactionId) != true) { "Remove purchase refund and share links first." }
        val amount = creditedMinor ?: row.amountMinor
        require(row.type == TransactionType.EXPENSE && row.status == TransactionStatus.CONFIRMED && row.currency == purchase.currency && !tied(transactionId) && amount in 1..row.amountMinor && amount <= -balance(shared)) { "Choose a confirmed expense up to the amount owed to this person." }
        val id = nextPaymentId++
        payments.value += DebtPayment(id, debtId, transactionId, Clock.System.now(), creditedMinor?.takeIf { it < row.amountMinor })
        return id
    }
    override suspend fun unlink(transactionId: Long) {
        val link = payments.value.firstOrNull { it.transactionId == transactionId }
        if (link != null && share(link.debtId) != null && transaction(transactionId)?.type == TransactionType.INCOME) require(payments.value.filter { it.debtId == link.debtId }.none { transaction(it.transactionId)?.type == TransactionType.EXPENSE }) { "Unlink return payments first." }
        payments.value = payments.value.filterNot { it.transactionId == transactionId }
    }
    override suspend fun markReminded(id: Long, due: LocalDate) { byId(id)?.let { save(it.copy(remindedFor = due)) } }
}

/**
 * Isolated demo goals relative to today: a dated trip part-way there, an emergency fund with a withdrawal,
 * and a contribution goal already reached. [entries] are seeded against the goals they belong to.
 */
class DemoGoals : GoalRepository {
    private val now = Clock.System.now()
    private val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
    private val japanStart = today.plus(-4, DateTimeUnit.MONTH)
    private val laptopDays = List(11) { today.plus(-(5 + 15 * it), DateTimeUnit.DAY) }
    private fun seeded(goalId: Long, kind: GoalEntryKind, amountMinor: Long, on: LocalDate) =
        GoalEntry(goalId = goalId, kind = kind, amountMinor = amountMinor, on = on, createdAt = now)
    private val goals = MutableStateFlow(listOf(
        Goal(1, "Japan trip", 15_000_000, GoalPlan.BY_DATE, deadline = today.plus(8, DateTimeUnit.MONTH), startedOn = japanStart, createdAt = now),
        Goal(2, "Emergency fund", 6_000_000, GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 250_000, startedOn = today.plus(-6, DateTimeUnit.MONTH), createdAt = now),
        Goal(3, "New laptop", 5_500_000, GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 500_000, startedOn = laptopDays.last(), createdAt = now),
    ))
    private val entries = MutableStateFlow((
        listOf(seeded(1, GoalEntryKind.SET_ASIDE, 2_000_000, japanStart)) +
            listOf(-3, -2, -1).map { seeded(1, GoalEntryKind.SET_ASIDE, 750_000, today.plus(it, DateTimeUnit.MONTH)) } +
            (-5..-2).map { seeded(2, GoalEntryKind.SET_ASIDE, 250_000, today.plus(it, DateTimeUnit.MONTH)) } +
            listOf(seeded(2, GoalEntryKind.WITHDRAWAL, 300_000, today.plus(-1, DateTimeUnit.MONTH))) +
            laptopDays.map { seeded(3, GoalEntryKind.SET_ASIDE, 500_000, it) }
    ).mapIndexed { i, e -> e.copy(id = i + 1L) })
    private var nextGoalId = goals.value.size + 1L
    private var nextEntryId = entries.value.size + 1L
    private val images = MutableStateFlow<Map<Long, ByteArray>>(emptyMap())
    private fun netOf(goalId: Long, excluding: Long = 0) = entries.value.filter { it.goalId == goalId && it.id != excluding }
        .sumOf { if (it.kind == GoalEntryKind.SET_ASIDE) it.amountMinor else -it.amountMinor }
    private fun checkWithdrawal(entry: GoalEntry, excluding: Long = 0) =
        require(entry.kind == GoalEntryKind.SET_ASIDE || entry.amountMinor <= netOf(entry.goalId, excluding)) {
            "You can't take out more than is set aside." }
    override fun observeGoals() = goals
    override fun observeEntries() = entries
    override suspend fun byId(id: Long) = goals.value.find { it.id == id }
    override suspend fun save(goal: Goal): Long {
        goal.validate()
        val id = goal.id.takeIf { it > 0 } ?: nextGoalId++
        goals.value = goals.value.filterNot { it.id == id } + goal.copy(id = id)
        return id
    }
    override suspend fun create(goal: Goal, entries: List<GoalEntry>, cover: ByteArray?): Long {
        require(entries.sumOf { if (it.kind == GoalEntryKind.SET_ASIDE) it.amountMinor else -it.amountMinor } >= 0) {
            "Removing this would leave the goal below zero." }
        val id = save(goal)
        this.entries.value = this.entries.value.filterNot { it.goalId == id } + entries.map { it.copy(id = nextEntryId++, goalId = id) }
        cover?.let { setImage(id, it) }
        return id
    }
    override suspend fun delete(id: Long) {
        goals.value = goals.value.filterNot { it.id == id }
        entries.value = entries.value.filterNot { it.goalId == id }
        images.value = images.value - id
    }
    override suspend fun addEntry(entry: GoalEntry): Long {
        checkWithdrawal(entry)
        val id = nextEntryId++
        entries.value = entries.value + entry.copy(id = id)
        return id
    }
    override suspend fun updateEntry(entry: GoalEntry) {
        checkWithdrawal(entry, entry.id)
        entries.value = entries.value.map { if (it.id == entry.id) entry else it }
    }
    override suspend fun deleteEntry(entry: GoalEntry) { entries.value = entries.value.filterNot { it.id == entry.id } }
    override suspend fun setAsideFromReminder(goalId: Long, on: LocalDate, amountMinor: Long): Long? {
        if (entries.value.any { it.goalId == goalId && it.reminderOn == on }) return null
        val id = nextEntryId++
        entries.value = entries.value + GoalEntry(id = id, goalId = goalId, kind = GoalEntryKind.SET_ASIDE, amountMinor = amountMinor,
            on = on, createdAt = Clock.System.now(), reminderOn = on)
        return id
    }
    override suspend fun markReminded(id: Long, on: LocalDate) { goals.value = goals.value.map { if (it.id == id) it.copy(remindedFor = on) else it } }
    override fun observeImage(goalId: Long) = images.map { it[goalId] }
    override suspend fun setImage(goalId: Long, jpeg: ByteArray) { images.value = images.value + (goalId to jpeg) }
    override suspend fun clearImage(goalId: Long) { images.value = images.value - goalId }
}

/** Sample to-dos that track the demo ledger's fuel and food spending, plus two notes. */
class DemoPlanner : PlannerRepository {
    private val now = Clock.System.now()
    private val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
    // DemoLedger numbers its categories in DEFAULT_EXPENSE_CATEGORIES order from 1.
    private fun category(name: String) = DEFAULT_EXPENSE_CATEGORIES.indexOf(name) + 1L
    private val todos = MutableStateFlow(listOf(
        Todo(1, "Card promo: 5 fuel top-ups", TodoPeriod.MONTHLY, TodoKind.SPEND_COUNT, categoryId = category("Transport"),
            targetCount = 5, minEachMinor = 50_000, startedOn = today, createdAt = now),
        Todo(2, "Groceries for the month", TodoPeriod.MONTHLY, TodoKind.SPEND_TOTAL, categoryId = category("Food"),
            targetMinor = 1_500_000, startedOn = today, createdAt = now),
        Todo(3, "Log cash spending", TodoPeriod.DAILY, startedOn = today, createdAt = now),
        Todo(4, "Confirm this week's captures", TodoPeriod.WEEKLY, startedOn = today, createdAt = now),
        Todo(5, "Pay the internet bill", TodoPeriod.MONTHLY, repeats = false, startedOn = today, createdAt = now),
    ))
    private val notes = MutableStateFlow(listOf(
        Note(1, "Rewards card promo", "Spend ₱500 or more on fuel five times this month to get ₱300 back.\nEnds on the 30th.",
            pinned = true, createdAt = now, updatedAt = now),
        Note(2, "Grocery list", "Rice, eggs, coffee, dish soap", createdAt = now - 2.days, updatedAt = now - 2.days),
    ))
    private var nextTodoId = todos.value.size + 1L
    private var nextNoteId = notes.value.size + 1L
    override fun observeTodos() = todos
    override fun observeNotes() = notes.map { list -> list.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updatedAt }) }
    override suspend fun todo(id: Long) = todos.value.find { it.id == id }
    override suspend fun note(id: Long) = notes.value.find { it.id == id }
    override suspend fun saveTodo(todo: Todo): Long {
        todo.validate()
        val id = todo.id.takeIf { it > 0 } ?: nextTodoId++
        val saved = todo.copy(id = id, title = todo.title.trim())
        todos.value = if (todos.value.any { it.id == id }) todos.value.map { if (it.id == id) saved else it } else (todos.value + saved).sortedBy { it.id }
        return id
    }
    override suspend fun deleteTodo(id: Long) { todos.value = todos.value.filterNot { it.id == id } }
    override suspend fun setDone(id: Long, periodStart: LocalDate?) { todos.value = todos.value.map { if (it.id == id) it.copy(doneFor = periodStart) else it } }
    override suspend fun saveNote(note: Note): Long {
        note.validate()
        val id = note.id.takeIf { it > 0 } ?: nextNoteId++
        notes.value = notes.value.filterNot { it.id == id } + note.copy(id = id, title = note.title.trim())
        return id
    }
    override suspend fun deleteNote(id: Long) { notes.value = notes.value.filterNot { it.id == id } }
}

/** One current statement for the demo card; edits are discarded with the demo. */
class DemoCardStatements(waiting: List<StatementDraft> = emptyList()) : CardStatementRepository {
    private val drafts = MutableStateFlow(waiting)
    override fun observeDrafts() = drafts
    override suspend fun confirmDraft(draftId: Long, statement: CardStatement, today: LocalDate): Long {
        val draft = requireNotNull(drafts.value.find { it.id == draftId }) { "This statement draft no longer exists." }
        require(statement.id == 0L && statement.cardAccountId == draft.cardAccountId) { "Choose the draft's card." }
        return save(statement, today).also { deleteDraft(draftId) }
    }
    override suspend fun restoreDraft(draft: StatementDraft) { drafts.value = drafts.value.filterNot { it.id == draft.id } + draft }
    override suspend fun deleteDraft(id: Long) { drafts.value = drafts.value.filterNot { it.id == id } }
    private val rows = MutableStateFlow(demoClosingOn(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date).let { closing ->
        listOf(CardStatement(1, DEMO_CARD_ID, closing, 1_420_050, 71_000, suggestedDueOn(closing, DEMO_DUE_DAY) ?: closing.plus(20, DateTimeUnit.DAY)))
    })
    override fun observeStatements() = rows
    override suspend fun save(statement: CardStatement, today: LocalDate): Long {
        statement.validate(today)
        require(rows.value.none { it.id != statement.id && it.cardAccountId == statement.cardAccountId && it.closingOn == statement.closingOn }) {
            "This card already has a statement for that closing date."
        }
        val id = if (statement.id != 0L) statement.id else (rows.value.maxOfOrNull { it.id } ?: 0) + 1
        rows.value = rows.value.filterNot { it.id == id } + statement.copy(id = id)
        return id
    }
    override suspend fun delete(id: Long) { rows.value = rows.value.filterNot { it.id == id } }
    fun hasStatements(cardAccountId: Long) = rows.value.any { it.cardAccountId == cardAccountId }
    fun deleteForCard(cardAccountId: Long) {
        rows.value = rows.value.filterNot { it.cardAccountId == cardAccountId }
        drafts.value = drafts.value.filterNot { it.cardAccountId == cardAccountId }
    }
}

/** Demo rules start empty, learn nothing and are discarded with the demo. */
class DemoMerchantRules : ph.notifly.domain.repository.MerchantRuleRepository {
    private val rows = MutableStateFlow(emptyList<ph.notifly.domain.model.MerchantRule>())
    override fun observe() = rows
    override suspend fun save(rule: ph.notifly.domain.model.MerchantRule): Long {
        val id = if (rule.id != 0L) rule.id else (rows.value.maxOfOrNull { it.id } ?: 0) + 1
        rows.value = rows.value.filterNot { it.id == id || (it.pattern == rule.pattern && it.match == rule.match && it.type == rule.type && it.sourceApp == rule.sourceApp) } + rule.copy(id = id)
        return id
    }
    override suspend fun delete(id: Long) { rows.value = rows.value.filterNot { it.id == id } }
    override suspend fun preview(rule: ph.notifly.domain.model.MerchantRule) = ph.notifly.domain.repository.RulePreview(0, 0)
    override suspend fun applyToWaiting(rule: ph.notifly.domain.model.MerchantRule) = 0
}

/** Demo notification templates are isolated in memory and discarded when demo mode ends. */
class DemoNotificationTemplates : ph.notifly.domain.repository.NotificationTemplateRepository {
    private val rows = MutableStateFlow(emptyList<ph.notifly.domain.model.NotificationTemplate>())
    override fun observe() = rows
    override suspend fun enabledFor(sourceApp: String) = rows.value.filter { it.sourceApp == sourceApp && it.enabled }
    override suspend fun save(template: ph.notifly.domain.model.NotificationTemplate): Long {
        template.validate()
        val pattern = template.pattern.trim().replace(Regex("\\s+"), " ")
        require(template.id != 0L || rows.value.count { it.sourceApp == template.sourceApp } <
            ph.notifly.domain.model.NotificationTemplate.MAX_PER_SOURCE) {
            "An app can have up to ${ph.notifly.domain.model.NotificationTemplate.MAX_PER_SOURCE} templates."
        }
        val id = if (template.id != 0L) template.id else (rows.value.maxOfOrNull { it.id } ?: 0) + 1
        require(rows.value.none { it.id != id && it.sourceApp == template.sourceApp && it.pattern.equals(pattern, ignoreCase = true) }) {
            "Another template for this app already uses this wording. Edit that one instead."
        }
        rows.value = rows.value.filterNot { it.id == id } + template.copy(id = id, pattern = pattern)
        return id
    }
    override suspend fun delete(id: Long) { rows.value = rows.value.filterNot { it.id == id } }
}

// Mirrors LedgerDao: carry-over belongs to a limit.
private fun Category.carryOnlyWithLimit() = if (budgetMinor == null || archived || parentId != null) copy(rollover = Rollover()) else this

/** Demo choices and expected income, discarded with the demo; never touches real settings. */
class DemoSpendable : ph.notifly.domain.repository.SpendableRepository {
    private val income = MutableStateFlow<List<ph.notifly.domain.model.ExpectedIncome>>(emptyList())
    private val choices = MutableStateFlow<Set<String>>(emptySet())
    override fun observeIncome() = income
    override fun observeChoices() = choices
    override suspend fun saveIncome(income: ph.notifly.domain.model.ExpectedIncome): Long {
        income.validate()
        val id = if (income.id != 0L) income.id else (this.income.value.maxOfOrNull { it.id } ?: 0) + 1
        this.income.value = this.income.value.filterNot { it.id == id } + income.copy(id = id)
        return id
    }
    override suspend fun deleteIncome(id: Long) { income.value = income.value.filterNot { it.id == id } }
    override suspend fun setChoice(key: String, on: Boolean) { choices.value = if (on) choices.value + key else choices.value - key }
}
