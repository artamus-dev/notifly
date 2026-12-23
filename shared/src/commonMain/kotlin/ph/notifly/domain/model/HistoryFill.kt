package ph.notifly.domain.model

/** How often confirmed entries with one description used each account and category. */
data class HistoryUse(val accounts: Map<Long, Int>, val categories: Map<Pair<Long?, String>, Int>)

typealias HistoryIndex = Map<Pair<TransactionType, String>, HistoryUse>

data class HistoryFill(val accountId: Long? = null, val category: Category? = null)

private fun historyTitle(title: String) = title.trim().lowercase()

/** Built once per ledger change, so typing a description never scans the ledger. */
fun historyIndex(transactions: List<Transaction>): HistoryIndex = transactions
    .filter { it.status == TransactionStatus.CONFIRMED && it.type != TransactionType.TRANSFER && it.title.isNotBlank() }
    .groupBy { it.type to historyTitle(it.title) }
    .mapValues { (_, rows) ->
        HistoryUse(rows.mapNotNull { it.accountId }.groupingBy { it }.eachCount(), rows.groupingBy { it.categoryId to it.category }.eachCount())
    }

/** The single most used open account and category for [title]; a tie or no history leaves that one null. */
fun HistoryIndex.fillFor(title: String, type: TransactionType, accounts: List<Account>, categories: List<Category>): HistoryFill {
    val use = this[type to historyTitle(title)] ?: return HistoryFill()
    val open = accounts.filterNot { it.archived }.map { it.id }.toSet()
    val active = categories.filter { !it.archived && it.type == type }
    val used = mutableMapOf<Category, Int>()
    use.categories.forEach { (key, count) ->
        val (id, name) = key
        val category = active.firstOrNull { if (id != null) it.id == id else it.name == name } ?: return@forEach
        used[category] = (used[category] ?: 0) + count
    }
    return HistoryFill(use.accounts.filterKeys { it in open }.single(), used.single())
}

private fun <K> Map<K, Int>.single(): K? {
    val best = values.maxOrNull() ?: return null
    return entries.singleOrNull { it.value == best }?.key
}
