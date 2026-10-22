package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class CardPlanPersistenceTest {
    private fun plan(cardAccountId: Long?) = Debt(name = "[TEST] Phone", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
        principalMinor = 3_600_000, totalPayableMinor = 3_600_000, installmentMinor = 300_000, installmentCount = 12,
        repeat = BillRepeat.MONTHLY, firstDueOn = LocalDate(2030, 11, 5), createdAt = Instant.fromEpochMilliseconds(0),
        cardAccountId = cardAccountId)

    @Test fun aPlanIsBilledOnlyToACardAndTakesNoPaymentLinks() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val ledger = db.ledgerDao()
            val debts = db.debtDao()
            val card = ledger.saveAccount(Account(name = "[TEST] Card", type = AccountType.CARD))
            val purchase = db.transactionDao().saveLocally(Transaction(title = "[TEST] Phone", amountMinor = 3_600_000,
                type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = "Shopping",
                occurredAt = Instant.fromEpochMilliseconds(1000), sourceApp = null, captureId = null, accountId = card).toEntity())

            assertFailsWith<IllegalArgumentException> { debts.save(plan(cardAccountId = 1).toEntity()) }
            val id = debts.save(plan(card).toEntity())
            assertEquals(card, debts.byId(id)!!.toDomain().cardAccountId)
            // Paying the card pays the plan, so no transaction can also count toward it.
            assertFailsWith<IllegalArgumentException> { debts.link(id, purchase, 0) }

            // A debt with linked payments can't switch to being billed by date: those payments would stop counting.
            val loan = debts.save(plan(null).toEntity())
            debts.link(loan, purchase, 0)
            assertFailsWith<IllegalArgumentException> { debts.save(plan(card).copy(id = loan).toEntity()) }

            // The card can't stop being a card, or be deleted, while a plan is billed to it.
            val empty = ledger.saveAccount(Account(name = "[TEST] Spare card", type = AccountType.CARD))
            debts.save(plan(empty).toEntity())
            assertFailsWith<IllegalArgumentException> { ledger.saveAccount(Account(empty, "[TEST] Spare card", AccountType.BANK)) }
            assertFailsWith<IllegalArgumentException> { ledger.deleteAccount(empty) }
        } finally { db.close() }
    }
}
