package ph.notifly.data.local

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import ph.notifly.domain.model.MAX_SYNC_INTEGER
import ph.notifly.domain.model.SyncAccountNames
import ph.notifly.domain.model.SyncContent
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.syncContentProblem

/** The v3 sync wire format. Contract: `docs/PROTOCOL.md` section 8 in the server repository. */
internal object TwoWayProtocol {
    const val CHANGES = "/api/v3/sync/changes"
    const val PAGE = 100
    private val uuid = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

    class Page(val rows: List<RemoteRow>, val headRevision: Long, val nextAfter: Long?)

    fun pagePath(after: Long) = "$CHANGES?after=$after&limit=$PAGE"

    fun page(json: JSONObject): Page = strict("The server sent changes this app cannot read. Nothing was changed.") {
        val rows = json.getJSONArray("rows")
        require(rows.length() <= PAGE)
        Page((0 until rows.length()).map { row(rows.getJSONObject(it)) }, whole(json, "headRevision"), optional(json, "nextAfter"))
    }

    fun request(changes: List<OutgoingChange>): JSONObject = JSONObject().put("changes", JSONArray().also { array ->
        changes.forEach { change ->
            array.put(JSONObject().put("changeId", change.changeId).put("syncId", change.syncId).put("baseRevision", change.baseRevision)
                .put("operation", if (change.content == null) "DELETE" else "UPSERT").apply {
                    change.content?.let { put("transaction", JSONObject().put("title", it.title).put("amountMinor", it.amountMinor)
                        .put("currency", it.currency).put("type", it.type.name).put("category", it.category)
                        .put("occurredAtMillis", it.occurredAtMillis).put("feeMinor", it.feeMinor)
                        .putAccountNames(change.accounts)) }
                })
        }
    })

    fun results(json: JSONObject, changes: List<OutgoingChange>): List<Pair<OutgoingChange, OutgoingResult>> =
        strict("Invalid sync acknowledgement. Pending changes were kept.") {
            val results = json.getJSONArray("results")
            require(results.length() == changes.size)
            val expected = changes.associateBy { it.changeId }.toMutableMap()
            (0 until results.length()).map { index ->
                val result = results.getJSONObject(index)
                val change = requireNotNull(expected.remove(whole(result, "changeId")))
                require(result.getString("syncId") == change.syncId)
                change to when (result.getString("outcome")) {
                    "APPLIED" -> OutgoingResult.Applied(whole(result, "revision"))
                    "CONFLICT" -> OutgoingResult.Conflict(row(result.getJSONObject("current")))
                    "UNKNOWN_BASE" -> OutgoingResult.UnknownBase
                    else -> throw IllegalArgumentException()
                }
            }
        }

    /** A row that cannot be identified or ordered fails the page; one with unusable content is only set aside. */
    private fun row(json: JSONObject): RemoteRow {
        val syncId = json.getString("syncId")
        require(uuid.matches(syncId))
        val revision = whole(json, "revision")
        require(revision > 0)
        val deleted = json.get("deleted") as? Boolean ?: throw IllegalArgumentException()
        val row = RemoteRow(syncId, revision, deleted, null, null, optional(json, "ownChangeId"), optional(json, "ownTransactionId"))
        if (deleted) return row
        val content = runCatching {
            val transaction = json.getJSONObject("transaction")
            fun text(key: String) = transaction.get(key) as String
            val type = text("type")
            val problem = syncContentProblem(text("title"), number(transaction, "amountMinor"), text("currency"), type, text("category"),
                number(transaction, "occurredAtMillis"), number(transaction, "feeMinor"))
            if (problem != null) return row.copy(problem = problem)
            SyncContent(text("title"), number(transaction, "amountMinor"), text("currency"), TransactionType.valueOf(type), text("category"),
                number(transaction, "occurredAtMillis"), number(transaction, "feeMinor"))
        }.getOrElse { return row.copy(problem = "Some details are missing or not exact.") }
        return row.copy(content = content)
    }

    /** Fractions, strings and values too large for Long are refused, never converted. */
    private fun number(json: JSONObject, key: String): Long = when (val value = json.get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw IllegalArgumentException()
    }

    private fun whole(json: JSONObject, key: String) = number(json, key).also { require(it in 0..MAX_SYNC_INTEGER) }
    private fun optional(json: JSONObject, key: String) = if (json.isNull(key)) null else whole(json, key)

    private inline fun <T> strict(message: String, block: () -> T): T = try { block() }
        catch (error: JSONException) { throw IllegalArgumentException(message, error) }
        catch (error: IllegalArgumentException) { throw IllegalArgumentException(message, error) }
}

/** A null name adds no key: the server refuses null, and keeps the name it has when the key is missing. */
internal fun JSONObject.putAccountNames(names: SyncAccountNames?): JSONObject =
    put("accountName", names?.account).put("toAccountName", names?.toAccount)
