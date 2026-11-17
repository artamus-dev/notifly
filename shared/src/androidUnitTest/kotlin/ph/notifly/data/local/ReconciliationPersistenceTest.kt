package ph.notifly.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class ReconciliationPersistenceTest {
    private val account = Account(1, "[TEST] Wallet", AccountType.WALLET,
        balanceMinor = 100_000, balanceAsOf = Instant.parse("2026-11-15T16:00:00Z"))
    private val row = Transaction(1, "[TEST] Entry", 1000, type = TransactionType.EXPENSE,
        status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Instant.parse("2026-11-16T01:00:00Z"),
        sourceApp = null, captureId = null, accountId = 1)
    private val day = LocalDate(2026, 11, 16)
    private val zone = TimeZone.of("Asia/Manila")
    private fun database(): AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext<Context>())
        .setDriver(AndroidSQLiteDriver()).build()

    @Test fun savedEvidenceSurvivesDeletionAndEditsThatCancelOutStayChanged() = runTest {
        val db = database()
        try {
            val dao = db.reconciliationDao()
            dao.saveAccount(account)
            dao.upsert(row.toEntity())
            val expected = compareAccount(account, listOf(row), emptyList(), day, zone, 99_000, setOf(1)).record
            dao.saveReconciliation(expected)
            assertEquals(expected.copy(id = 1), dao.reconciliations(1).single().toDomain())
            // A future transaction does not affect a past statement.
            dao.upsert(row.copy(id = 2, occurredAt = Instant.parse("2026-11-17T01:00:00Z")).toEntity())
            assertFalse(dao.reconciliations(1).single().toDomain().changed)
            // A label edit carries no financial change.
            dao.upsert(row.copy(title = "[TEST] Renamed").toEntity())
            assertFalse(dao.reconciliations(1).single().toDomain().changed)
            dao.upsert(row.copy(amountMinor = 2000).toEntity())
            dao.upsert(row.toEntity())
            assertTrue(dao.reconciliations(1).single().toDomain().changed)
            dao.delete(1)
            val saved = dao.reconciliations(1).single().toDomain()
            assertEquals(expected.evidence, saved.evidence)
            assertEquals(setOf(1L), saved.matchedIds)
            assertEquals(99_000, saved.ledgerMinor)
            assertEquals(100_000, dao.accountById(1)!!.balanceMinor)
        } finally { db.close() }
    }

    @Test fun exactUndoInsertInvalidatesNewComparisonAndKeepsOriginalEvidence() = runTest {
        val db = database()
        try {
            val dao = db.reconciliationDao()
            dao.saveAccount(account)
            dao.upsert(row.toEntity())
            dao.saveReconciliation(compareAccount(account, listOf(row), emptyList(), day, zone, 99_000, setOf(1)).record)
            dao.delete(1)
            val fresh = compareAccount(account, emptyList(), dao.reconciliations(1).map { it.toDomain() }, day, zone, 100_000, emptySet()).record
            dao.saveReconciliation(fresh)

            dao.insertExact(row.toEntity())

            val records = dao.reconciliations(1).map { it.toDomain() }
            assertEquals(2, records.size)
            assertTrue(records.all { it.changed })
            assertEquals(setOf(1L), records.single { it.ledgerMinor == 99_000L }.matchedIds)
            assertEquals(row.amountMinor, records.single { it.ledgerMinor == 99_000L }.evidence.single().amountMinor)
        } finally { db.close() }
    }

    @Test fun staleSavesFailAndAccountCheckpointEditsInvalidateEvidence() = runTest {
        val db = database()
        try {
            val dao = db.reconciliationDao()
            dao.saveAccount(account)
            dao.upsert(row.toEntity())
            val expected = compareAccount(account, listOf(row), emptyList(), day, zone, 99_000, setOf(1)).record
            dao.upsert(row.copy(amountMinor = 2000).toEntity())
            assertFailsWith<IllegalArgumentException> { dao.saveReconciliation(expected) }
            assertTrue(dao.reconciliations(1).isEmpty())
            dao.upsert(row.toEntity())
            dao.saveReconciliation(expected)
            dao.saveAccount(account.copy(balanceMinor = 0))
            assertTrue(dao.reconciliations(1).single().toDomain().changed)
            dao.validateRestoredReconciliations()
            assertTrue(dao.reconciliations(1).single().toDomain().changed)
            val saved = dao.reconciliations(1).single().record
            dao.insertReconciliation(saved.copy(id = 0, externalMinor = Long.MIN_VALUE, ledgerMinor = Long.MAX_VALUE,
                changed = true, reconciled = false))
            assertFailsWith<IllegalArgumentException> { dao.validateRestoredReconciliations() }
        } finally { db.close() }
    }

    @Test fun restoredTemporalEvidenceIsValidatedBeforeChangedOrMissingAccountReturns() = runTest {
        val invalid = listOf<(ReconciliationEntity) -> ReconciliationEntity>(
            { it.copy(zone = "Invalid/Zone") },
            { it.copy(day = "not-a-day") },
            { it.copy(endMillis = it.endMillis + 1) },
        )
        for (alter in invalid) for (changed in listOf(false, true)) for ((accountId, type) in listOf(1L to "WALLET", 1L to "BANK", 99L to "WALLET")) {
            val db = database()
            try {
                val dao = db.reconciliationDao()
                dao.saveAccount(account)
                val record = compareAccount(account, emptyList(), emptyList(), day, zone, 100_000, emptySet()).record
                val entity = ReconciliationEntity(id = 0, accountId = accountId, accountType = type,
                    anchorMinor = record.anchorMinor, anchorMillis = record.anchorMillis, startMillis = record.startMillis,
                    endMillis = record.endMillis, day = record.day, zone = record.zone, externalMinor = record.externalMinor,
                    ledgerMinor = record.ledgerMinor, reconciled = record.reconciled, changed = changed)
                dao.insertReconciliation(alter(entity))
                assertFails { dao.validateRestoredReconciliations() }
            } finally { db.close() }
        }

        for ((accountId, type) in listOf(1L to "WALLET", 1L to "BANK", 99L to "WALLET")) {
            val db = database()
            try {
                val dao = db.reconciliationDao()
                dao.saveAccount(account)
                val record = compareAccount(account, emptyList(), emptyList(), day, zone, 100_000, emptySet()).record
                dao.insertReconciliation(ReconciliationEntity(id = 0, accountId = accountId, accountType = type,
                    anchorMinor = record.anchorMinor, anchorMillis = record.anchorMillis, startMillis = record.startMillis,
                    endMillis = record.endMillis, day = record.day, zone = record.zone, externalMinor = record.externalMinor,
                    ledgerMinor = record.ledgerMinor, reconciled = record.reconciled, changed = accountId == 1L && type == "WALLET"))
                dao.validateRestoredReconciliations()
                assertTrue(dao.reconciliations(accountId).single().toDomain().changed)
            } finally { db.close() }
        }
    }

    @Test fun migrationFrom33KeepsLedgerAndAddsEmptyEvidenceTables() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "reconciliation-migration-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/33.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,100000,0,0,1,0)")
            sqlite.version = 33
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver()).addMigrations(*databaseMigrations).build()
        try {
            assertEquals(100_000, db.ledgerDao().accountById(1)!!.balanceMinor)
            assertTrue(db.reconciliationDao().allReconciliations().isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun confirmationReassignmentAndTransferFeeEditsInvalidateOriginalEvidence() = runTest {
        val db = database()
        try {
            val dao = db.reconciliationDao()
            dao.saveAccount(account)
            val other = account.copy(id = 2, name = "[TEST] Other")
            dao.saveAccount(other)
            val pending = row.copy(status = TransactionStatus.NEEDS_REVIEW)
            dao.upsert(pending.toEntity())
            dao.saveReconciliation(compareAccount(account, listOf(pending), emptyList(), day, zone, 100_000, emptySet()).record)
            dao.upsert(row.toEntity())
            assertTrue(dao.reconciliations(1).single().toDomain().changed)
            val source = compareAccount(account, listOf(row), emptyList(), day, zone, 99_000, setOf(1)).record
            dao.saveReconciliation(source)
            dao.upsert(row.copy(accountId = 2).toEntity())
            assertTrue(dao.reconciliations(1).all { it.toDomain().changed })
            val transfer = row.copy(accountId = 1, type = TransactionType.TRANSFER, toAccountId = 2, feeMinor = 500)
            dao.upsert(transfer.toEntity())
            dao.saveReconciliation(compareAccount(account, listOf(transfer), emptyList(), day, zone, 98_500, setOf(1)).record)
            dao.saveReconciliation(compareAccount(other, listOf(transfer), emptyList(), day, zone, 101_000, emptySet()).record)
            assertFalse(dao.reconciliations(2).single().toDomain().reconciled)
            dao.upsert(transfer.copy(feeMinor = 600).toEntity())
            assertTrue(dao.reconciliations(1).all { it.toDomain().changed })
            assertTrue(dao.reconciliations(2).single().toDomain().changed)
            dao.saveAccount(account.copy(balanceAsOf = Instant.parse("2026-11-18T00:00:00Z")))
            // A restored, already-changed comparison remains readable after moving its anchor past the statement.
            dao.validateRestoredReconciliations()
            assertTrue(dao.reconciliations(1).all { it.toDomain().changed })
        } finally { db.close() }
    }
}
