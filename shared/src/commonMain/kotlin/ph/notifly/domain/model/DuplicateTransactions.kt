package ph.notifly.domain.model

/** Only explicit Reference IDs participate. Trim outer whitespace; preserve case, punctuation and internal spaces. */
fun List<NotificationIdentifier>?.duplicateReferences(): Set<String> = orEmpty()
    .filter { it.type == IdentifierType.REFERENCE }
    .mapNotNull { it.value.trim().takeIf(String::isNotEmpty) }.toSet()

fun Transaction.hasDuplicateReference(other: Transaction): Boolean =
    amountMinor == other.amountMinor && currency == other.currency &&
        identifiers.duplicateReferences().any { it in other.identifiers.duplicateReferences() }

/** Connected reference matches, including multiple IDs on a receipt and groups larger than two. */
fun duplicateGroup(transaction: Transaction, rows: List<Transaction>): List<Transaction> {
    val references = transaction.identifiers.duplicateReferences().toMutableSet()
    if (references.isEmpty()) return listOf(transaction)
    val remaining = rows.filter { it.id != transaction.id && it.amountMinor == transaction.amountMinor && it.currency == transaction.currency }.toMutableList()
    val group = mutableListOf(transaction)
    do {
        val matched = remaining.filter { row -> row.identifiers.duplicateReferences().any { it in references } }
        matched.forEach { references += it.identifiers.duplicateReferences() }
        group += matched
        remaining.removeAll(matched.toSet())
    } while (matched.isNotEmpty())
    return group.sortedBy { it.id }
}

/** Ordinary confirmation must never choose a winner implicitly, including the original review row. */
fun List<Transaction>.requiresDuplicateResolution(): Boolean = any { it.status == TransactionStatus.DUPLICATE }
