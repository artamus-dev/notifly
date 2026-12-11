package ph.notifly.data.local

import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class TransactionRecoveryTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private fun row(title: String, type: TransactionType = TransactionType.EXPENSE, status: TransactionStatus = TransactionStatus.CONFIRMED) =
        Transaction(title = title, amountMinor = 9_000_000_123L, type = type, status = status, category = "Other",
            occurredAt = now, sourceApp = null, captureId = null, accountId = 1,
            toAccountId = if (type == TransactionType.TRANSFER) 2 else null, feeMinor = if (type == TransactionType.TRANSFER) 123L else 0L)

    @Test fun mixedRowsAndRelationshipsAreRestoredExactly() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            suspend fun save(t: Transaction) = repo.byId(repo.upsert(t))!!
            val missionId = db.plannerDao().upsertTodo(Todo(title = "mission", period = TodoPeriod.MONTHLY, kind = TodoKind.SPEND_TOTAL, targetMinor = 1000, startedOn = LocalDate(2026, 10, 1), createdAt = now).toEntity())
            val payment = save(row("payment").copy(todoId = missionId))
            val transfer = save(row("transfer", TransactionType.TRANSFER))
            val pending = save(row("pending", status = TransactionStatus.NEEDS_REVIEW))
            val disbursement = save(row("disbursement", TransactionType.INCOME))
            val date = LocalDate(2026, 10, 3)
            val billId = db.billDao().save(Bill(name = "bill", amountMinor = 100, startsOn = date, repeat = BillRepeat.ONCE,
                status = TransactionStatus.CONFIRMED, createdAt = now).toEntity())
            db.billDao().settle(billId, date, payment.id, 1234567L)
            val debtId = db.debtDao().save(Debt(name = "debt", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
                principalMinor = 1000, totalPayableMinor = 1000, disbursementTransactionId = disbursement.id, createdAt = now).toEntity())
            db.debtDao().link(debtId, payment.id, 7654321L, 333L)
            val billBefore = db.billDao().byId(billId)
            val billPayments = db.billDao().observePayments().first()
            val debtBefore = db.debtDao().byId(debtId)
            val debtPayments = db.debtDao().observePayments().first()
            val net = repo.observeConfirmedNetMinor().first()
            val rows = listOf(payment, transfer, pending, disbursement)
            val undo = repo.deleteRecoverably(rows + payment)
            assertTrue(repo.observeAll().first().isEmpty())
            assertEquals(0L, repo.observeConfirmedNetMinor().first())
            undo()
            assertEquals(rows.map { it.copy(revision = it.revision + 1) }.toSet(), repo.observeAll().first().toSet())
            assertEquals(net, repo.observeConfirmedNetMinor().first())
            assertEquals(billBefore, db.billDao().byId(billId))
            assertEquals(billPayments, db.billDao().observePayments().first())
            assertEquals(debtBefore, db.debtDao().byId(debtId))
            assertEquals(debtPayments, db.debtDao().observePayments().first())
            assertFailsWith<IllegalArgumentException> { undo() }
            assertEquals(rows.map { it.copy(revision = it.revision + 1) }.toSet(), repo.observeAll().first().toSet())
        } finally { db.close() }
    }

    @Test fun staleSelectionAndReusedIdLeaveEntireBatchAndQueueUntouched() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val dao = db.transactionDao()
            val repo = TransactionRepositoryImpl(dao, bills = db.billDao(), database = db)
            val first = repo.byId(repo.upsert(row("first")))!!
            val second = repo.byId(repo.upsert(row("second", status = TransactionStatus.NEEDS_REVIEW)))!!
            repo.deleteRecoverably(emptyList())()
            assertFailsWith<IllegalArgumentException> { repo.deleteRecoverably(listOf(first, second.copy(title = "stale"))) }
            assertEquals(setOf(first, second), repo.observeAll().first().toSet())
            val undo = repo.deleteRecoverably(listOf(first, second))
            val replacement = repo.byId(repo.upsert(first.copy(title = "replacement")))!!
            val beforeQueue = dao.pendingChanges()
            assertFailsWith<IllegalArgumentException> { undo() }
            assertEquals(listOf(replacement), repo.observeAll().first())
            assertEquals(beforeQueue, dao.pendingChanges())
        } finally { db.close() }
    }

    @Test fun changedBillParentRejectsWholeRestore() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val payment = repo.byId(repo.upsert(row("payment")))!!
            val other = repo.byId(repo.upsert(row("other")))!!
            val date = LocalDate(2026, 10, 3)
            val billId = db.billDao().save(Bill(name = "bill", amountMinor = 100, startsOn = date, repeat = BillRepeat.ONCE,
                status = TransactionStatus.CONFIRMED, createdAt = now).toEntity())
            db.billDao().settle(billId, date, payment.id, 123L)
            val undo = repo.deleteRecoverably(listOf(payment, other))
            db.billDao().upsert(db.billDao().byId(billId)!!.copy(name = "changed"))
            val queue = db.transactionDao().pendingChanges()
            assertFailsWith<IllegalArgumentException> { undo() }
            assertTrue(repo.observeAll().first().isEmpty())
            assertEquals(queue, db.transactionDao().pendingChanges())
            assertTrue(db.billDao().observePayments().first().isEmpty())
        } finally { db.close() }
    }
    @Test fun changedOrMissingParentsRejectRestoreWithoutWriting() = runTest {
        for (change in listOf("missing bill", "missing debt", "missing mission", "missing account", "missing category", "changed debt", "changed mission")) {
            val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
            try {
                db.seedTestAccounts()
                val dao = db.transactionDao()
                val bills = db.billDao()
                val debts = db.debtDao()
                val planner = db.plannerDao()
                val repo = TransactionRepositoryImpl(dao, bills = bills, database = db)
                val categoryId = db.ledgerDao().saveCategory(Category(name = "Recovery", type = TransactionType.EXPENSE))
                val missionId = planner.upsertTodo(Todo(title = "mission", period = TodoPeriod.MONTHLY, kind = TodoKind.SPEND_TOTAL,
                    targetMinor = 1000, startedOn = LocalDate(2026, 10, 1), createdAt = now).toEntity())
                val payment = repo.byId(repo.upsert(row("payment").copy(category = "Recovery", categoryId = categoryId, todoId = missionId)))!!
                val other = repo.byId(repo.upsert(row("other")))!!
                val date = LocalDate(2026, 10, 3)
                val billId = bills.save(Bill(name = "bill", amountMinor = 100, startsOn = date, repeat = BillRepeat.ONCE,
                    status = TransactionStatus.CONFIRMED, createdAt = now).toEntity())
                bills.settle(billId, date, payment.id, 123L)
                val debtId = debts.save(Debt(name = "debt", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
                    principalMinor = 1000, totalPayableMinor = 1000, createdAt = now).toEntity())
                debts.link(debtId, payment.id, 456L, 333L)
                val undo = repo.deleteRecoverably(listOf(payment, other))
                when (change) {
                    "missing bill" -> bills.delete(billId)
                    "missing debt" -> debts.delete(debtId)
                    "missing mission" -> planner.deleteTodo(missionId)
                    "missing account" -> db.ledgerDao().deleteAccount(payment.accountId)
                    "missing category" -> db.ledgerDao().deleteCategory(categoryId, null)
                    "changed debt" -> debts.upsert(debts.byId(debtId)!!.copy(name = "changed"))
                    "changed mission" -> planner.upsertTodo(planner.todo(missionId)!!.copy(title = "changed"))
                }
                suspend fun state() = listOf(dao.all(), bills.byId(billId), bills.paymentsFor(billId), debts.byId(debtId),
                    debts.paymentsForDebt(debtId), planner.todo(missionId), dao.accountById(payment.accountId),
                    dao.categoryById(categoryId), dao.pendingChanges())
                val before = state()
                assertFailsWith<IllegalArgumentException>(change) { undo() }
                assertEquals(before, state(), change)
                assertTrue(dao.all().isEmpty(), change)
            } finally { db.close() }
        }
    }

    @Test fun duplicateReferenceRejectsWholeRestore() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val ref = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "RECOVERY-123"))
            val original = repo.byId(repo.upsert(row("original").copy(identifiers = ref)))!!
            val other = repo.byId(repo.upsert(row("other")))!!
            val undo = repo.deleteRecoverably(listOf(original, other))
            val replacement = repo.byId(repo.upsert(row("replacement").copy(identifiers = ref)))!!
            val queue = db.transactionDao().pendingChanges()
            assertFailsWith<IllegalArgumentException> { undo() }
            assertEquals(listOf(replacement), repo.observeAll().first())
            assertEquals(queue, db.transactionDao().pendingChanges())
        } finally { db.close() }
    }

    @Test fun storageFailureDuringRestoreRollsBackRowsAndQueueAndCanRetry() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val first = repo.byId(repo.upsert(row("first")))!!
            val second = repo.byId(repo.upsert(row("second")))!!
            val undo = repo.deleteRecoverably(listOf(first, second))
            val queue = db.transactionDao().pendingChanges()
            db.useWriterConnection { it.usePrepared("CREATE TRIGGER fail_recovery BEFORE INSERT ON transactions WHEN NEW.title = 'second' BEGIN SELECT RAISE(ABORT, 'test failure'); END") { statement -> statement.step() } }
            assertFails { undo() }
            assertTrue(repo.observeAll().first().isEmpty())
            assertEquals(queue, db.transactionDao().pendingChanges())
            db.useWriterConnection { it.usePrepared("DROP TRIGGER fail_recovery") { statement -> statement.step() } }
            undo()
            assertEquals(setOf(first.copy(revision = first.revision + 1), second.copy(revision = second.revision + 1)), repo.observeAll().first().toSet())
        } finally { db.close() }
    }

    @Test fun unchangedDuplicateSiblingSurvivesUndoWithExactStatuses() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val ref = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "SIBLING-123"))
            val original = repo.byId(repo.upsert(row("original").copy(identifiers = ref)))!!
            val sibling = repo.byId(repo.upsert(row("sibling").copy(identifiers = ref)))!!
            assertEquals(TransactionStatus.DUPLICATE, sibling.status)
            val undo = repo.deleteRecoverably(listOf(original))
            assertEquals(listOf(sibling), repo.observeAll().first())
            undo()
            assertEquals(setOf(original.copy(revision = original.revision + 1), sibling), repo.observeAll().first().toSet())
            assertEquals(TransactionStatus.CONFIRMED, repo.byId(original.id)!!.status)
            assertEquals(TransactionStatus.DUPLICATE, repo.byId(sibling.id)!!.status)
        } finally { db.close() }
    }

}
