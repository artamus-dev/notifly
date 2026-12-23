package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Weeks start on Monday and months on the 1st, as the budget widget does. */
enum class TodoPeriod { DAILY, WEEKLY, MONTHLY }

/**
 * CHECK is ticked by hand. SPEND_COUNT ("5 gas purchases of at least ₱500") and SPEND_TOTAL ("₱15,000 on groceries")
 * tick themselves from confirmed expenses and explicitly linked transfers in the period; review rows show apart.
 */
enum class TodoKind { CHECK, SPEND_COUNT, SPEND_TOTAL }

const val TODO_TITLE_MAX = 60
const val TODO_COUNT_MAX = 99

/**
 * A daily, weekly or monthly to-do. A repeating to-do starts fresh each period; a one-off belongs to the period
 * containing [startedOn] and ends with it. [categoryId] (with its subcategories) and [accountId] narrow which
 * expenses a spending to-do counts; null means any. [doneFor] is the period start a CHECK to-do was ticked for.
 */
data class Todo(
    val id: Long = 0,
    val title: String,
    val period: TodoPeriod,
    val kind: TodoKind = TodoKind.CHECK,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val targetCount: Int? = null,
    val minEachMinor: Long? = null,
    val targetMinor: Long? = null,
    val repeats: Boolean = true,
    val doneFor: LocalDate? = null,
    val startedOn: LocalDate,
    val createdAt: Instant,
)

/**
 * Checks user-entered fields without modifying the to-do.
 *
 * @throws IllegalArgumentException with a message for the user when a field is invalid.
 */
fun Todo.validate() {
    require(title.isNotBlank()) { "Enter a title." }
    require(title.trim().length <= TODO_TITLE_MAX) { "Keep the title to $TODO_TITLE_MAX characters." }
    when (kind) {
        TodoKind.CHECK -> require(targetCount == null && minEachMinor == null && targetMinor == null && categoryId == null && accountId == null) {
            "A mission you tick by hand doesn't take tracking targets or filters." }
        TodoKind.SPEND_COUNT -> {
            require(targetCount != null && targetCount in 1..TODO_COUNT_MAX) { "Enter how many times, from 1 to $TODO_COUNT_MAX." }
            require(minEachMinor == null || minEachMinor > 0) { "Enter a minimum above zero, or leave it blank." }
            require(targetMinor == null) { "Counting transactions doesn't take a total." }
        }
        TodoKind.SPEND_TOTAL -> {
            require(targetMinor != null && targetMinor > 0) { "Enter a total above zero." }
            require(targetCount == null && minEachMinor == null) { "An amount total doesn't take a count or minimum each." }
        }
    }
}

/** The first day of the period containing [day]. */
fun TodoPeriod.start(day: LocalDate): LocalDate = when (this) {
    TodoPeriod.DAILY -> day
    TodoPeriod.WEEKLY -> day.minus(day.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    TodoPeriod.MONTHLY -> LocalDate(day.year, day.month, 1)
}

/** The last day of the period containing [day]. */
fun TodoPeriod.end(day: LocalDate): LocalDate = when (this) {
    TodoPeriod.DAILY -> day
    TodoPeriod.WEEKLY -> start(day).plus(6, DateTimeUnit.DAY)
    TodoPeriod.MONTHLY -> start(day).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
}

/** True when a one-off to-do's period is over; repeating to-dos never end. */
fun Todo.endedBy(today: LocalDate): Boolean = !repeats && period.start(startedOn) < period.start(today)

/** The period this to-do is measured over on [today]: the current one, or a one-off's own period. */
fun Todo.windowOn(today: LocalDate): ClosedRange<LocalDate> {
    val anchor = if (repeats) today else startedOn
    return period.start(anchor)..period.end(anchor)
}

/** Expense categories this to-do counts: its category and every category beneath it, or null for any. */
private fun Todo.categoryScope(categories: List<Category>): Set<Long>? {
    val root = categoryId ?: return null
    val scope = mutableSetOf(root)
    var grew = true
    while (grew) {
        grew = false
        categories.forEach { if (it.parentId != null && it.parentId in scope && scope.add(it.id)) grew = true }
    }
    return scope
}

/** Rows without a category ID (older captures, imports) match by category name, as Stats does. */
private fun Transaction.inCategories(ids: Set<Long>, names: Set<String>): Boolean =
    categoryId?.let { it in ids } ?: (category.lowercase() in names)

/**
 * Progress of [todo] over its window on [today]. Only confirmed transactions count toward [countDone] and [doneMinor];
 * matching rows still in review are kept in [countPending] and [pendingMinor] so they can be shown apart.
 */
data class TodoProgress(
    val todo: Todo,
    val window: ClosedRange<LocalDate>,
    val counted: List<Transaction> = emptyList(),
    val pending: List<Transaction> = emptyList(),
    val excludedIds: Set<Long> = emptySet(),
    internal val purchases: Map<Long, Long> = emptyMap(),
) {
    /** A split purchase is one purchase, however many lines it has. */
    fun purchaseCount(rows: List<Transaction>): Int = rows.distinctBy { purchases.purchaseOf(it.id) }.size

    /** Mission tags cover whole purchases, so adding one line of a split adds the rest. */
    fun hasSplitLine(rows: List<Transaction>): Boolean = rows.any { it.id in purchases }

    val countDone: Int get() = purchaseCount(counted)
    internal val listedIds: Set<Long> by lazy { (counted.asSequence() + pending.asSequence()).map { it.id }.toSet() + excludedIds }
    val countPending: Int get() = purchaseCount(pending)
    val doneMinor: Long get() = counted.sumOf { it.amountMinor }
    val pendingMinor: Long get() = pending.sumOf { it.amountMinor }

    /** A tick-off to-do is also done by a confirmed expense or transfer tagged to it; only the hand tick can be undone. */
    val doneByTag: Boolean get() = todo.kind == TodoKind.CHECK && counted.isNotEmpty()

    val done: Boolean get() = when (todo.kind) {
        TodoKind.CHECK -> todo.doneFor == window.start || doneByTag
        TodoKind.SPEND_COUNT -> countDone >= (todo.targetCount ?: Int.MAX_VALUE)
        TodoKind.SPEND_TOTAL -> doneMinor >= (todo.targetMinor ?: Long.MAX_VALUE)
    }

    /** Share of the target reached, in thousandths so money never passes through floating point. */
    val fraction: Float get() = when (todo.kind) {
        TodoKind.CHECK -> if (done) 1f else 0f
        TodoKind.SPEND_COUNT -> todo.targetCount?.let { target -> countDone.coerceAtMost(target) * 1000 / target / 1000f } ?: 0f
        TodoKind.SPEND_TOTAL -> todo.targetMinor?.let { targetMinor -> scaledShare(doneMinor, targetMinor, 1000).let { thousandths -> thousandths / 1000f } } ?: 0f
    }

    /** How many more qualifying purchases, or how much more spending, the target still needs. */
    val countLeft: Int get() = ((todo.targetCount ?: 0) - countDone).coerceAtLeast(0)
    val leftMinor: Long get() = ((todo.targetMinor ?: 0L) - doneMinor).coerceAtLeast(0L)
}

private fun Map<Long, Long>.purchaseOf(id: Long): Long = this[id] ?: id

/**
 * floor([part] × [scale] / [whole]) with [part] clamped to 0..[whole], exact for any Long amounts. Direct
 * multiplication overflows once [whole] passes Long.MAX_VALUE / [scale]; there the product is built by repeated
 * addition modulo [whole], which stays below 2 × [whole] and so fits in a ULong.
 */
fun scaledShare(part: Long, whole: Long, scale: Int): Int {
    if (whole <= 0L) return 0
    val clamped = part.coerceIn(0L, whole)
    if (whole <= Long.MAX_VALUE / scale) return (clamped * scale / whole).toInt()
    val p = clamped.toULong(); val w = whole.toULong()
    var quotient = 0; var remainder = 0UL
    repeat(scale) { remainder += p; if (remainder >= w) { remainder -= w; quotient++ } }
    return quotient
}

/**
 * Measures [todo] against [transactions] for [today]. A spending to-do counts expenses dated inside its window, on
 * its account when it has one, in its category or a subcategory when it has one. SPEND_COUNT counts purchases:
 * [purchases] maps each split line to its anchor, and the minimum applies to the sum of a purchase's matching lines.
 * A tagged expense or transfer counts whatever its category or account, still inside the window
 * and above the minimum; a tick-off to-do counts only tagged rows. Transfers never match automatically; income never counts.
 */
fun todoProgress(todo: Todo, transactions: List<Transaction>, categories: List<Category>, today: LocalDate,
                 zone: TimeZone, purchases: Map<Long, Long>, exclusions: List<MissionTransactionExclusion> = emptyList()): TodoProgress {
    val window = todo.windowOn(today)
    val scope = todo.categoryScope(categories)
    val names = scope?.let { ids -> categories.filter { it.id in ids && it.type == TransactionType.EXPENSE }.map { it.name.lowercase() }.toSet() }.orEmpty()
    val byCount = todo.kind == TodoKind.SPEND_COUNT
    var excluded = exclusions.filter { it.todoId == todo.id }.map { it.transactionId }.toSet()
    if (byCount) {
        val excludedPurchases = excluded.map { purchases.purchaseOf(it) }.toSet()
        excluded = excluded + purchases.filterValues { it in excludedPurchases }.keys
    }
    var matches = transactions.filter { t ->
        val tagged = todo.id != 0L && t.todoId == todo.id
        t.id !in excluded && t.amountMinor > 0 && t.currency == Currencies.DEFAULT &&
            (t.type == TransactionType.EXPENSE || tagged && t.type == TransactionType.TRANSFER) &&
            t.occurredAt.toLocalDateTime(zone).date in window &&
            (tagged || todo.kind != TodoKind.CHECK && (todo.accountId == null || t.accountId == todo.accountId) &&
                (scope == null || t.inCategories(scope, names)))
    }
    if (byCount) matches = matches.groupBy { purchases.purchaseOf(it.id) }.values
        .filter { lines -> lines.sumOf { it.amountMinor } >= (todo.minEachMinor ?: 1L) }.flatten()
    matches = matches.sortedByDescending { it.occurredAt }
    return TodoProgress(todo, window,
        counted = matches.filter { it.status == TransactionStatus.CONFIRMED },
        pending = matches.filter { it.status == TransactionStatus.NEEDS_REVIEW }, excludedIds = excluded, purchases = purchases)
}

const val NOTE_TITLE_MAX = 80
/**
 * Reuse progress matching after applying the proposed tag; never silently replace another tag. Rows this progress
 * already lists (by category or account) are excluded, since tagging them would change nothing. Tagging one line of a
 * split purchase tags them all, so its other lines are read from [transactions].
 */
fun TodoProgress.canAttach(transaction: Transaction, transactions: List<Transaction>, zone: TimeZone): Boolean {
    if (todo.id == 0L || transaction.todoId != null || transaction.amountMinor <= 0L) return false
    if (transaction.id in listedIds) return false
    val lines = purchases[transaction.id]?.let { anchor -> transactions.filter { purchases[it.id] == anchor } }.orEmpty()
        .ifEmpty { listOf(transaction) }
    if (todo.kind == TodoKind.SPEND_COUNT && lines.any { it.id in listedIds }) return false
    val proposed = todoProgress(todo, lines.map { it.copy(todoId = todo.id) }, emptyList(), window.start, zone, purchases)
    if (proposed.counted.isEmpty() && proposed.pending.isEmpty()) return false
    return true
}

/** The [selected] rows that attaching would tag, including the other selected lines of a tagged split purchase. */
fun TodoProgress.attachable(selected: List<Transaction>, transactions: List<Transaction>, zone: TimeZone): List<Transaction> {
    val byId = transactions.associateBy { it.id }
    val tagged = selected.mapNotNull { byId[it.id] }.filter { canAttach(it, transactions, zone) }.map { purchases.purchaseOf(it.id) }.toSet()
    return selected.filter { purchases.purchaseOf(it.id) in tagged }
}

const val NOTE_BODY_MAX = 10_000

/** A free-text note the person writes; kept on the device with the rest of the ledger. */
data class Note(
    val id: Long = 0,
    val title: String,
    val body: String,
    val pinned: Boolean = false,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/**
 * Checks user-entered fields without modifying the note.
 *
 * @throws IllegalArgumentException with a message for the user when a field is invalid.
 */
fun Note.validate() {
    require(title.isNotBlank() || body.isNotBlank()) { "Write something first." }
    require(title.trim().length <= NOTE_TITLE_MAX) { "Keep the title to $NOTE_TITLE_MAX characters." }
    require(body.length <= NOTE_BODY_MAX) { "Keep the note to ${NOTE_BODY_MAX / 1000},000 characters." }
}

/** The note's title, or its first line when untitled. */
val Note.heading: String get() = title.trim().ifEmpty { body.trim().lineSequence().first().take(NOTE_TITLE_MAX) }
