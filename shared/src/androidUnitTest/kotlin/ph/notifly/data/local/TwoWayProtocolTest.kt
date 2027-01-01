package ph.notifly.data.local

import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.SyncAccountNames
import ph.notifly.domain.model.SyncContent
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.syncAccountName
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class TwoWayProtocolTest {
    private val id = "00000000-0000-4000-8000-000000000001"
    private val content = SyncContent("[TEST] Lunch", 1250, "PHP", TransactionType.EXPENSE, "Food", 1_790_000_000_000, 0)

    private fun page(row: String) = TwoWayProtocol.page(JSONObject("""{"rows":[$row],"headRevision":9,"nextAfter":null}"""))
    private fun row(amount: String = "1250", currency: String = "PHP", type: String = "EXPENSE", fee: String = "0", title: String = "[TEST] Lunch") =
        page("""{"syncId":"$id","revision":4,"deleted":false,"ownChangeId":null,"ownTransactionId":7,"transaction":{"title":"$title",
            "amountMinor":$amount,"currency":"$currency","type":"$type","category":"Food","occurredAtMillis":1790000000000,"feeMinor":$fee}}""").rows.single()

    @Test fun readsRowsExactly() {
        assertEquals(RemoteRow(id, 4, false, content, ownTransactionId = 7), row())
        assertEquals(RemoteRow(id, 5, true, null), page("""{"syncId":"$id","revision":5,"deleted":true,"ownChangeId":null,"ownTransactionId":null}""").rows.single())
    }

    @Test fun unusableContentIsSetAsideAndNeverConverted() {
        listOf(row("12.5"), row("\"1250\""), row("0"), row("-5"), row("9007199254740992"), row("1e30"), row("9007199254740991", type = "TRANSFER", fee = "1"),
            row(currency = "USD"), row(type = "REFUND"), row(fee = "1"), row(title = " "), row(title = "x".repeat(1001))).forEach {
            assertNull(it.content)
            assertNotNull(it.problem)
        }
    }

    @Test fun unidentifiableRowsFailThePage() {
        listOf("""{"syncId":"x","revision":5,"deleted":true}""", """{"syncId":"$id","revision":0,"deleted":true}""",
            """{"syncId":"$id","revision":"5","deleted":true}""", """{"syncId":"$id","revision":5}""").forEach {
            assertFailsWith<IllegalArgumentException> { page(it) }
        }
    }

    @Test fun sendsOnlyAllowListedFields() {
        val json = TwoWayProtocol.request(listOf(OutgoingChange(3, id, 0, content), OutgoingChange(4, id, 2, null))).getJSONArray("changes")
        assertEquals(setOf("title", "amountMinor", "currency", "type", "category", "occurredAtMillis", "feeMinor"),
            json.getJSONObject(0).getJSONObject("transaction").keys().asSequence().toSet())
        assertEquals("DELETE", json.getJSONObject(1).getString("operation"))
        assertFalse(json.getJSONObject(1).has("transaction"))
    }

    @Test fun accountNamesAreSentOnlyWhenKnown() {
        fun sent(names: SyncAccountNames?) = TwoWayProtocol.request(listOf(OutgoingChange(3, id, 0, content, names)))
            .getJSONArray("changes").getJSONObject(0).getJSONObject("transaction")
        val transfer = sent(SyncAccountNames("[TEST] BPI", "[TEST] GCash"))
        assertEquals("[TEST] BPI" to "[TEST] GCash", transfer.getString("accountName") to transfer.getString("toAccountName"))
        val expense = sent(SyncAccountNames("[TEST] BPI"))
        assertEquals("[TEST] BPI", expense.getString("accountName"))
        assertFalse(expense.has("toAccountName"))
    }

    @Test fun accountNamesFitTheServersLimit() {
        assertEquals("[TEST] BPI", syncAccountName(" [TEST] BPI\u00A0"))
        assertNull(syncAccountName("\uFEFF "))
        assertEquals("x".repeat(200), syncAccountName("x".repeat(201)))
        assertEquals("x".repeat(199), syncAccountName("x".repeat(199) + "\uD83D\uDCB0"))
        assertEquals("x".repeat(199), syncAccountName("x".repeat(199) + " y"))
    }

    @Test fun acknowledgementsMustMatchTheBatch() {
        val batch = listOf(OutgoingChange(3, id, 0, content))
        fun parse(result: String) = TwoWayProtocol.results(JSONObject("""{"results":[$result]}"""), batch)
        assertEquals(OutgoingResult.Applied(8), parse("""{"changeId":3,"syncId":"$id","outcome":"APPLIED","revision":8}""").single().second)
        listOf("", """{"changeId":4,"syncId":"$id","outcome":"APPLIED","revision":8}""", """{"changeId":3,"syncId":"$id","outcome":"APPLIED","revision":null}""",
            """{"changeId":3,"syncId":"$id","outcome":"CONFLICT","revision":8}""", """{"changeId":3,"syncId":"$id","outcome":"MAYBE"}""").forEach {
            assertFailsWith<IllegalArgumentException> { parse(it) }
        }
    }
}
