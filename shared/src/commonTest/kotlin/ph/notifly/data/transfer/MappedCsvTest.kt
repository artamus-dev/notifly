package ph.notifly.data.transfer

import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.ColumnMapping
import ph.notifly.domain.model.MappedDateFormat
import ph.notifly.domain.model.TransactionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MappedCsvTest {
    private val signed = ColumnMapping("Bank", date = "Date", description = "Details", amount = "Amount", reference = "Ref")

    @Test fun parsesSignedAmountsExactly() {
        val rows = MappedCsv.decode("Date,Details,Amount,Ref,Extra\n2026-03-10,Coffee,\"-1,250.50\",R1,x\n2026-03-11,Salary,500.5,,y", signed, TimeZone.UTC)
        val a = rows[0].entry!!.transaction
        assertEquals(125_050L, a.amountMinor); assertEquals(TransactionType.EXPENSE, a.type)
        assertEquals("R1", a.identifiers!!.single().value)
        assertEquals(50_050L, rows[1].entry!!.transaction.amountMinor); assertNull(rows[1].entry!!.transaction.identifiers)
    }

    @Test fun debitCreditColumnsAndBadRowsAreIsolated() {
        val m = ColumnMapping("Bank", "Date", "Details", debit = "Out", credit = "In", dateFormat = MappedDateFormat.DAY_FIRST)
        val rows = MappedCsv.decode("Date,Details,Out,In\n10/03/2026,A,5.00,\n11/03/2026,B,,7\n12/03/2026,C,1,1\n99/99/2026,D,1,\n13/03/2026,,1,", m, TimeZone.UTC)
        assertEquals(TransactionType.EXPENSE, rows[0].entry!!.transaction.type)
        assertEquals(TransactionType.INCOME, rows[1].entry!!.transaction.type)
        assertTrue(rows.drop(2).all { it.entry == null && it.problem!!.startsWith("Row ") })
    }

    @Test fun rejectsLossyOrAmbiguousAmounts() {
        listOf("1.234", "abc", "", "1e3", "0.00").forEach { v ->
            val r = MappedCsv.decode("Date,Details,Amount,Ref\n2026-03-10,A,$v,", signed, TimeZone.UTC).single()
            assertNull(r.entry, v)
        }
        assertEquals(-1_200L, MappedCsv.parseMinor("(12.00)"))
    }

    @Test fun missingMappedColumnFails() {
        val e = runCatching { MappedCsv.decode("Date,Details\n", signed, TimeZone.UTC) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
    }
}
