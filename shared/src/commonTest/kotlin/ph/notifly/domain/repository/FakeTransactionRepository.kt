package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.duplicateGroup
import ph.notifly.domain.model.hasDuplicateReference
import kotlin.time.Instant

class FakeTransactionRepository : TransactionRepository {

    private val store = MutableStateFlow<List<Transaction>>(emptyList())
    private var nextId = 1L

    override fun observeAll(): Flow<List<Transaction>> = store

    override fun observeByStatus(status: TransactionStatus): Flow<List<Transaction>> =
        store.map { list -> list.filter { it.status == status } }

    override fun observeConfirmedSince(since: Instant, limit: Int): Flow<List<Transaction>> =
        store.map { list ->
            list.filter { it.status == TransactionStatus.CONFIRMED && it.occurredAt >= since }
                .sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.createdAt })
                .take(limit)
        }

    override suspend fun byId(id: Long): Transaction? =
        store.value.firstOrNull { it.id == id }

    override suspend fun upsert(transaction: Transaction): Long {
        val id = if (transaction.id == 0L) nextId++ else transaction.id
        val updated = transaction.copy(id = id, status = if (transaction.id == 0L && store.value.any { transaction.hasDuplicateReference(it) })
            TransactionStatus.DUPLICATE else transaction.status)
        store.update { list ->
            list.filterNot { it.id == id } + updated
        }
        return id
    }

    override suspend fun delete(id: Long) {
        store.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun deleteRecoverably(expected: List<Transaction>): suspend () -> Unit {
        val selected = expected.distinctBy { it.id }
        require(expected.groupBy { it.id }.values.all { group -> group.all { it == group.first() } })
        require(selected.all { byId(it.id) == it })
        store.value = store.value.filterNot { row -> selected.any { it.id == row.id } }
        var restored = false
        return {
            check(!restored && selected.all { byId(it.id) == null })
            store.value = store.value + selected
            restored = true
        }
    }

    override suspend fun resolveDuplicates(keepId: Long, candidateIds: Set<Long>): Long {
        val kept = requireNotNull(byId(keepId))
        val group = duplicateGroup(kept, store.value)
        if (group.size == 1 && kept.status == TransactionStatus.CONFIRMED && candidateIds.filter { it != keepId }.none { byId(it) != null }) return keepId
        require(keepId in candidateIds && group.map { it.id }.toSet() == candidateIds && group.any { it.status == TransactionStatus.DUPLICATE })
        store.value = store.value.filterNot { it.id in candidateIds } + kept.copy(status = TransactionStatus.CONFIRMED,
            identifiers = group.flatMap { it.identifiers.orEmpty() }.distinct().takeIf { it.isNotEmpty() })
        return keepId
    }

    override suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit): Int {
        onProgress(0)
        val known = store.value.map { it.copy(id = 0, captureId = null, status = TransactionStatus.NEEDS_REVIEW) }.toMutableSet()
        val legacy = known.map { it.copy(identifiers = null) }.toMutableSet()
        val added = transactions.map { it.copy(id = 0, captureId = null, status = TransactionStatus.NEEDS_REVIEW) }.filter {
            val fresh = if (it.identifiers.orEmpty().none { id -> id.type == ph.notifly.domain.model.IdentifierType.REFERENCE && id.value.isNotBlank() })
                legacy.add(it.copy(identifiers = null)) else known.add(it)
            known.add(it); legacy.add(it.copy(identifiers = null)); fresh
        }
        added.forEach { upsert(it) }
        transactions.indices.forEach { onProgress(it + 1) }
        return added.size
    }

    override fun observeConfirmedNetMinor(): Flow<Long> =
        store.map { list ->
            list.filter { it.status == TransactionStatus.CONFIRMED }
                .sumOf { txn ->
                    when (txn.type) {
                        TransactionType.INCOME -> txn.amountMinor
                        TransactionType.EXPENSE -> -txn.amountMinor
                        TransactionType.TRANSFER -> 0L
                    }
                }
        }
}
