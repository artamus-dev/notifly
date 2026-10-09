package ph.notifly.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @Test fun upgradeFromVersion13PreservesBudgetsAndCreatesFinancialTables() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-13-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/13.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO categories(id,name,nameKey,type,archived,budgetMinor,preferencesImported) VALUES (1,'Food','food','EXPENSE',0,12500,1)")
            sqlite.version = 13
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(12_500L, db.ledgerDao().categories().single().budgetMinor)
            assertEquals(1, db.ledgerDao().observeFinancialConfig().first()?.id)
            assertEquals(emptyList(), db.ledgerDao().observeBudgetGroups().first())
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun upgradeFromVersion9KeepsExistingAmountsAndDefaultsFeeToZero() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-9-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/9.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (1,'Existing',12345,'PHP','INCOME','CONFIRMED','Other',1000,1000,'',1)")
            sqlite.version = 9
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val row = db.transactionDao().observeAll().first().single()
            assertEquals(12345L, row.amountMinor)
            assertEquals(0L, row.feeMinor)
            assertEquals(12345L, db.transactionDao().observeConfirmedNetMinor().first())
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun upgradeFromVersion13KeepsAccountsCountedTowardTheBalance() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-13-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/13.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported) VALUES (1,'Existing','existing','BANK',0,12345,1000,0,1)")
            sqlite.version = 13
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val account = db.ledgerDao().observeAccounts().first().single()
            assertEquals(12345L, account.balanceMinor)
            assertEquals(false, account.excludedFromBalance)
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun upgradeFromOriginalDatabasePreservesLedgerAndSeedsOnlyConfirmedPhpQueue() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/1.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO transactions VALUES (1, 'Confirmed', 100, 'PHP', 'INCOME', 'CONFIRMED', 'Other', 0, NULL, NULL, '')")
            sqlite.execSQL("INSERT INTO transactions VALUES (2, 'Review', 999, 'PHP', 'EXPENSE', 'NEEDS_REVIEW', 'Other', 0, NULL, NULL, '')")
            sqlite.execSQL("INSERT INTO transactions VALUES (3, 'Legacy dollar', 500, 'USD', 'INCOME', 'CONFIRMED', 'Other', 0, NULL, NULL, '')")
            sqlite.version = 1
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(3, db.transactionDao().observeAll().first().size)
            assertEquals(100L, db.transactionDao().observeConfirmedNetMinor().first())
            assertEquals(1L, db.transactionDao().pendingChanges().single().transactionId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion6KeepsAllowedAppsAndDefaultsFinanceOff() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-6-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/6.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
            }
            sqlite.execSQL("INSERT INTO allowed_apps VALUES ('com.maya', 'Maya', 'Wallet', 1, 3)")
            sqlite.version = 6
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val app = db.allowedAppDao().observeAll().first().single()
            assertEquals(3, app.capturedCount)
            assertEquals(false, app.finance)
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun upgradeFromVersion8PreservesAppLegsLegacyRowsAndAccountBaselines() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-8-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/8.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO allowed_apps VALUES ('bank','My bank','Bank',1,3,1),('wallet','Wallet','Wallet',1,4,1)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,sourceApp,captureId,note,fromApp,toApp) VALUES (10,'Transfer',500,'PHP','TRANSFER','CONFIRMED','Transfer',300,400,'bank',NULL,'','bank','wallet'), (11,'Manual',200,'PHP','EXPENSE','NEEDS_REVIEW','Coffee',100,100,NULL,NULL,'',NULL,NULL), (12,'Incomplete transfer',100,'PHP','TRANSFER','NEEDS_REVIEW','Transfer',500,500,'bank',NULL,'','bank',NULL)")
            sqlite.execSQL("INSERT INTO pending_changes(transactionId,operation) VALUES (10,'UPSERT')")
            sqlite.version = 8
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val rows = db.transactionDao().observeAll().first()
            assertEquals(setOf(10L,11L,12L), rows.map { it.id }.toSet())
            val accounts = db.ledgerDao().accounts()
            val bank = accounts.single { it.legacyPackage == "bank" }
            val wallet = accounts.single { it.legacyPackage == "wallet" }
            val transfer = rows.single { it.id == 10L }
            assertEquals(bank.id, transfer.accountId)
            assertEquals(wallet.id, transfer.toAccountId)
            assertEquals("CONFIRMED", transfer.status)
            assertEquals(400L, transfer.createdAtMillis)
            assertEquals(0L, transfer.feeMinor)
            assertEquals("Legacy", accounts.single { it.id == rows.single { it.id == 11L }.accountId }.name)
            assertEquals("Legacy transfer destination", accounts.single { it.id == rows.single { it.id == 12L }.toAccountId }.name)
            assertEquals("Coffee", db.ledgerDao().categoryById(rows.single { it.id == 11L }.categoryId!!)!!.name)
            val balance = ManualBalance(9000, kotlin.time.Instant.fromEpochMilliseconds(200))
            db.ledgerDao().importPreferences(mapOf("bank" to balance), mapOf("Coffee" to 1000L))
            assertEquals(9000L, db.ledgerDao().accountById(bank.id)!!.balanceMinor)
            assertEquals(200L, db.ledgerDao().accountById(bank.id)!!.balanceAsOfMillis)
            assertEquals(10L, db.transactionDao().pendingChanges().single().transactionId)
            db.ledgerDao().importPreferences(mapOf("bank" to balance), mapOf("Coffee" to 1000L))
            assertEquals(accounts.size, db.ledgerDao().accounts().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion16AddsDebtsWhoseLinksFollowTransactionDeletes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-16-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/16.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'Wallet','wallet','WALLET',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (1,'[TEST] Loan in',1800000,'PHP','INCOME','CONFIRMED','Other',1000,1000,'',1), (2,'[TEST] Payment',185000,'PHP','EXPENSE','CONFIRMED','Other',2000,2000,'',1), (3,'[TEST] Salary',50000,'PHP','INCOME','CONFIRMED','Other',3000,3000,'',1)")
            sqlite.version = 16
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val debts = db.debtDao()
            val id = debts.save(DebtEntity(name = "[TEST] Loan", counterparty = "", direction = "I_OWE", kind = "OPEN", principalMinor = 1_800_000,
                totalPayableMinor = 1_800_000, paidBeforeMinor = 0, installmentMinor = null, installmentCount = null, repeats = null,
                firstDueDay = null, disbursementTransactionId = 1, note = "", paidOffAtMillis = null, remindedForDay = null, createdAtMillis = 0))
            debts.link(id, 2, 0)
            // An income can't pay a debt you owe, and a transaction links to one debt only.
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.link(id, 3, 0) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.link(id, 1, 0) }
            // Changing a linked payment's type would leave a broken link, so it is refused.
            val payment = db.transactionDao().byId(2)!!
            kotlin.test.assertFailsWith<IllegalArgumentException> { db.transactionDao().saveLocally(payment.copy(type = "INCOME")) }
            db.transactionDao().deleteLocally(2)
            db.transactionDao().deleteLocally(1)
            assertEquals(emptyList(), debts.observePayments().first())
            assertEquals(null, debts.byId(id)!!.disbursementTransactionId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion14KeepsDraftsAndDefaultsTheirFeeToZero() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-14-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/14.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO captured_drafts(id,captureId,title,amountMinor,type,inbound,occurredAtMillis,sourceApp,accountId,toAccountId,accountHint) VALUES (1,NULL,'[TEST] Draft',15000,'EXPENSE',0,1000,'',NULL,NULL,NULL)")
            sqlite.version = 14
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val draft = db.ledgerDao().drafts().single()
            assertEquals(15_000L, draft.amountMinor)
            assertEquals(0L, draft.feeMinor)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
