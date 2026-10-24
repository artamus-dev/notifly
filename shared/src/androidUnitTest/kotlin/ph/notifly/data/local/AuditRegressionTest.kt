package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.BillRepeat
import ph.notifly.domain.model.DebtDirection

@RunWith(RobolectricTestRunner::class)
class AuditRegressionTest {
    private suspend fun database() = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build().also { it.seedTestAccounts() }

    private fun bill(day: LocalDate, repeats: BillRepeat, amount: Long, status: String = "NEEDS_REVIEW") = BillEntity(
        name = "Rent", amountMinor = amount, category = "Bills", accountId = 1, startsOnDay = day.toEpochDays(),
        repeats = repeats.name, settled = 0, status = status, detected = true, sourceApp = "bank",
        captureId = null, remindedForDay = null, createdAtMillis = 0)

    @Test
    fun `confirm keeps later one time occurrences separate whether prior was settled or unpaid`() = runTest {
        val db = database()
        try {
            val dao = db.billDao()
            for ((priorDay, settle) in listOf(LocalDate(2026, 10, 1) to true, LocalDate(2026, 11, 1) to false)) {
                val oldId = dao.save(bill(priorDay, BillRepeat.ONCE, 10_000, "CONFIRMED"))
                if (settle) dao.settle(oldId, priorDay, null, 1)
                val nextDay = if (priorDay.monthNumber == 10) LocalDate(2026, 11, 1) else LocalDate(2026, 12, 1)
                val draftId = dao.save(bill(nextDay, BillRepeat.ONCE, 12_000))
                dao.confirm(draftId)
                assertEquals(10_000L, dao.byId(oldId)!!.amountMinor)
                assertEquals(12_000L, dao.byId(draftId)!!.amountMinor)
                assertEquals("CONFIRMED", dao.byId(draftId)!!.status)
            }
        } finally { db.close() }
    }

    @Test
    fun `confirm merges same one time occurrence and preserves recurring schedule`() = runTest {
        val db = database()
        try {
            val dao = db.billDao()
            val day = LocalDate(2026, 10, 1)
            val onceId = dao.save(bill(day, BillRepeat.ONCE, 10_000, "CONFIRMED"))
            val sameOccurrence = dao.save(bill(day, BillRepeat.ONCE, 12_000))
            dao.confirm(sameOccurrence)
            assertEquals(12_000L, dao.byId(onceId)!!.amountMinor)
            assertEquals(null, dao.byId(sameOccurrence))

            val recurring = dao.save(bill(day, BillRepeat.MONTHLY, 8_000, "CONFIRMED"))
            val detected = dao.save(bill(LocalDate(2026, 11, 1), BillRepeat.MONTHLY, 9_000))
            dao.confirm(detected)
            assertEquals(day.toEpochDays(), dao.byId(recurring)!!.startsOnDay)
            assertEquals(BillRepeat.MONTHLY.name, dao.byId(recurring)!!.repeats)
            assertEquals(9_000L, dao.byId(recurring)!!.amountMinor)
        } finally { db.close() }
    }

    private fun debt(direction: DebtDirection, id: Long = 0) = DebtEntity(id = id, name = "Loan", counterparty = "A",
        direction = direction.name, kind = "OPEN", principalMinor = 10_000, totalPayableMinor = 10_000,
        paidBeforeMinor = 0, installmentMinor = null, installmentCount = null, repeats = null, firstDueDay = null,
        disbursementTransactionId = null, note = "", paidOffAtMillis = null, remindedForDay = null, createdAtMillis = 1)

    private suspend fun expense(db: AppDatabase) = db.transactionDao().upsert(TransactionEntity(title = "Payment",
        amountMinor = 1000, currency = "PHP", type = "EXPENSE", status = "CONFIRMED", category = "Misc",
        occurredAtMillis = 1, sourceApp = null, captureId = null, note = "", accountId = 1))

    @Test
    fun `direction change with incompatible linked payment is rejected without changing debt or link`() = runTest {
        val db = database()
        try {
            val debts = db.debtDao()
            val debtId = debts.save(debt(DebtDirection.I_OWE))
            val transactionId = expense(db)
            debts.link(debtId, transactionId, 1)
            val error = assertFailsWith<IllegalArgumentException> { debts.save(debt(DebtDirection.OWED_TO_ME, debtId)) }
            assertEquals("Unlink this debt's payments before changing its direction.", error.message)
            assertEquals(DebtDirection.I_OWE.name, debts.byId(debtId)!!.direction)
            assertEquals(debtId, debts.observePayments().first().single().debtId)
        } finally { db.close() }
    }

    @Test
    fun `unchanged direction with linked payment and unlinked direction change are allowed`() = runTest {
        val db = database()
        try {
            val debts = db.debtDao()
            val linkedId = debts.save(debt(DebtDirection.I_OWE))
            val transactionId = expense(db)
            debts.link(linkedId, transactionId, 1)
            debts.save(debt(DebtDirection.I_OWE, linkedId))
            val unlinkedId = debts.save(debt(DebtDirection.I_OWE))
            debts.save(debt(DebtDirection.OWED_TO_ME, unlinkedId))
            assertEquals(DebtDirection.OWED_TO_ME.name, debts.byId(unlinkedId)!!.direction)
        } finally { db.close() }
    }
}
