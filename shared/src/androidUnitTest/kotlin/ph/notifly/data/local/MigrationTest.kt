package ph.notifly.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.Rollover
import ph.notifly.domain.model.TransactionType
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @Test fun upgradeFrom51KeepsReceiptsOfOlderMergedTransfersBlocked() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-51-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/51.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            listOf("kept" to "NEEDS_REVIEW", "lost" to "NEEDS_REVIEW", "draft" to "NEEDS_REVIEW", "unread" to "UNRECOGNIZED").forEachIndexed { i, (id, result) ->
                sqlite.execSQL("INSERT INTO raw_captures(id,sourceApp,capturedAtMillis,result,reason,fingerprint) VALUES (${i + 1},'[TEST]',1000,'$result','[TEST]','$id')")
                sqlite.execSQL("INSERT INTO capture_receipts(fingerprint) VALUES ('$id')")
            }
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,captureId,note) VALUES (1,'[TEST] Transfer',50000,'PHP','TRANSFER','CONFIRMED','Transfer',1000,1000,1,'')")
            sqlite.execSQL("INSERT INTO captured_drafts(id,captureId,title,amountMinor,type,occurredAtMillis,sourceApp) VALUES (1,3,'[TEST] Draft',15000,'EXPENSE',1000,'')")
            sqlite.version = 51
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.rawCaptureDao()
            assertEquals(mapOf(1L to "kept", 2L to null, 3L to "draft", 4L to "unread"),
                dao.observeLog(null).first().associate { it.id to it.fingerprint })
            listOf("kept", "lost", "draft", "unread").forEach { dao.releaseUnusedReceipt(it) }
            assertEquals(listOf(true, true, true, false), listOf("kept", "lost", "draft", "unread").map { dao.hasReceipt(it) })
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom50AddsEmptySyncStateAndKeepsTheUploadQueue() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-50-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/50.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO pending_changes(id,transactionId,operation) VALUES (41,7,'DELETE')")
            sqlite.version = 50
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(PendingChangeEntity(41, 7, "DELETE"), db.transactionDao().pendingChanges().single())
            assertTrue(db.syncDao().records().isEmpty())
            assertNull(db.syncDao().savedState())
            db.syncDao().saveState(SyncStateEntity())
            assertEquals(SyncStateEntity(), db.syncDao().state())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom49KeepsCategoriesAndMarksNoneAsFees() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-49-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/49.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO categories(id,name,nameKey,type,archived,budgetMinor,preferencesImported,rollover,rolloverStartDay,carryMinor) VALUES (4,'[TEST] Card fees','[test] card fees','EXPENSE',0,50000,1,'SURPLUS',20000,1250)")
            sqlite.version = 49
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val ledger = db.ledgerDao()
            val kept = CategoryEntity(4, "[TEST] Card fees", "[test] card fees", "EXPENSE", false, 50_000, true, null, "SURPLUS", 20_000, 1_250)
            assertEquals(kept, ledger.categoryById(4))
            ledger.saveCategory(kept.toDomain().copy(countsAsFees = true))
            assertEquals(kept.copy(countsAsFees = true), ledger.categoryById(4))
            ledger.saveBudgetPlan(FinancialConfiguration(), mapOf(4L to 60_000L), emptyList())
            assertEquals(kept.copy(countsAsFees = true, budgetMinor = 60_000), ledger.categoryById(4))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom48KeepsStatementsAndAddsEmptyDrafts() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-48-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/48.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO card_statements(id,cardAccountId,closingDay,closingBalanceMinor,minimumDueMinor,dueDay) VALUES (3,1,20000,500000,50000,20020)")
            sqlite.version = 48
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(CardStatementEntity(3, 1, 20000, 500_000, 50_000, 20020), db.cardStatementDao().byId(3))
            assertTrue(db.cardStatementDao().observeDrafts().first().isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom47DefaultsAccountsToPesosAndLocksCurrencyOnceUsed() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-47-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/47.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','CONFIRMED','Food',100,100,'',1,3)")
            sqlite.version = 47
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val ledger = db.ledgerDao()
            assertEquals("PHP", ledger.accounts().single().currency)
            assertEquals(500L, db.transactionDao().byId(7)!!.amountMinor)
            val pesoWallet = ledger.accounts().single().toDomain(emptyList())
            assertEquals("Currency can't change once the account has transactions or is used by bills, goals or plans.",
                assertFailsWith<IllegalArgumentException> { ledger.saveAccount(pesoWallet.copy(currency = "USD")) }.message)
            val usd = ledger.saveAccount(Account(name = "[TEST] Dollars", type = AccountType.BANK, currency = "USD"))
            val usd2 = ledger.saveAccount(Account(name = "[TEST] More dollars", type = AccountType.BANK, currency = "USD"))
            fun row(account: Long, currency: String, to: Long? = null) = TransactionEntity(title = "[TEST] Row", amountMinor = 1250, currency = currency,
                type = if (to == null) "EXPENSE" else "TRANSFER", status = "CONFIRMED", category = "Food", occurredAtMillis = 200,
                sourceApp = null, captureId = null, note = "", accountId = account, toAccountId = to)
            assertFailsWith<IllegalArgumentException> { db.transactionDao().saveLocally(row(usd, "PHP")) }
            assertFailsWith<IllegalArgumentException> { db.transactionDao().saveLocally(row(1, "USD")) }
            assertFailsWith<IllegalArgumentException> { db.transactionDao().saveLocally(row(usd, "USD", to = 1)) }
            db.transactionDao().saveLocally(row(usd, "USD", to = usd2))
            assertFailsWith<IllegalArgumentException> { ledger.saveAccount(ledger.accounts().first { it.id == usd2 }.toDomain(emptyList()).copy(currency = "EUR")) }
            assertFailsWith<IllegalArgumentException> { ledger.saveAccount(Account(name = "[TEST] Card", type = AccountType.CARD, currency = "USD")) }
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom46KeepsTransactionsAndAddsTagsThatFollowDeletes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-46-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/46.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','CONFIRMED','Food',100,100,'',1,3)")
            sqlite.version = 46
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.transactionDao()
            assertEquals(500L, dao.byId(7)!!.amountMinor)
            assertTrue(dao.observeTags().first().isEmpty())
            val tag = dao.createTag("[TEST] Trip")
            dao.setTransactionTags(7, setOf(tag))
            assertEquals(3L, dao.byId(7)!!.revision)
            dao.deleteLocally(7)
            assertTrue(dao.observeTransactionTags().first().isEmpty())
            assertEquals(1, dao.observeTags().first().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom43AddsEmptyLocalNotificationTemplatesAndKeepsTransactions() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-43-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/43.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','NEEDS_REVIEW','Food',100,100,'',1,1)")
            sqlite.version = 43
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(500L, db.transactionDao().byId(7)!!.amountMinor)
            val dao = db.notificationTemplateDao()
            assertTrue(dao.observe().first().isEmpty())
            val template = NotificationTemplate(
                sourceApp = "ph.test.bank",
                pattern = "[TEST] Paid PHP {amount}",
                type = TransactionType.EXPENSE,
            )
            val id = dao.put(template.toEntity())
            val saved = dao.enabledFor(template.sourceApp).single().toDomain()
            assertEquals(template, saved.copy(id = 0))
            assertEquals(id, saved.id)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom45KeepsBillsOnFixedDatesWithPaymentsAndRejectsReschedulingIntoHistory() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-45-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/45.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            val jan5 = kotlinx.datetime.LocalDate.parse("2026-01-05").toEpochDays()
            sqlite.execSQL("INSERT INTO bills(id,name,amountMinor,category,startsOnDay,repeats,settled,status,detected,createdAtMillis) VALUES (3,'[TEST] Water',85000,'Bills',$jan5,'MONTHLY',1,'CONFIRMED',0,0)")
            sqlite.execSQL("INSERT INTO bill_payments(id,billId,dueOnDay,transactionId,settledAtMillis) VALUES (1,3,$jan5,NULL,0)")
            sqlite.version = 45
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val bill = db.billDao().byId(3)!!.toDomain()
            assertEquals(ph.notifly.domain.model.BillRepeat.MONTHLY, bill.repeat)
            assertEquals(0, bill.windowDays)
            assertNull(bill.statementDay)
            assertEquals(kotlinx.datetime.LocalDate.parse("2026-02-05"), bill.nextDue)
            assertEquals(1, db.billDao().paymentsFor(3).size)
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                db.billDao().save(bill.copy(startsOn = kotlinx.datetime.LocalDate.parse("2026-01-05"), repeat = ph.notifly.domain.model.BillRepeat.BIWEEKLY).toEntity())
            }
            val moved = bill.copy(startsOn = kotlinx.datetime.LocalDate.parse("2026-01-31"), repeat = ph.notifly.domain.model.BillRepeat.STATEMENT,
                statementDay = 10, daysAfterStatement = 21, windowDays = 7)
            db.billDao().save(moved.toEntity())
            val saved = db.billDao().byId(3)!!.toDomain()
            assertEquals(moved.copy(settled = 0), saved)
            assertEquals(kotlinx.datetime.LocalDate.parse("2026-01-31"), saved.nextDue)
            assertEquals(1, db.billDao().paymentsFor(3).size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom44KeepsAllowedAppsUnmarkedAndAddsEmptySenderBlocks() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-44-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/44.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO allowed_apps(packageName,label,kind,listening,capturedCount,finance) VALUES ('com.test.chat','[TEST] Chat','Messaging',1,4,0)")
            sqlite.version = 44
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val app = db.allowedAppDao().observeAll().first().single()
            assertEquals(4, app.capturedCount)
            assertEquals(false, app.unverifiedMessagingSource)
            assertTrue(db.allowedAppDao().observeBlockedSenders().first().isEmpty())
            db.allowedAppDao().setMessagingSettings("com.test.chat", true, listOf(BlockedSenderEntity("com.test.chat", "promo", "Promo")))
            assertEquals(listOf("Promo"), db.allowedAppDao().blockedSenderLabels("com.test.chat"))
            assertEquals(true, db.allowedAppDao().observeAll().first().single().unverifiedMessagingSource)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom42KeepsTransactionsAndAddsPurchaseLinesThatFollowDeletes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-42-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/42.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','NEEDS_REVIEW','Food',100,100,'',1,1)")
            sqlite.version = 42
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.transactionDao()
            assertEquals(500L, dao.byId(7)!!.amountMinor)
            assertNull(dao.anchorOf(7))
            assertEquals(listOf(7L), dao.purchaseGroup(7).map { it.id })
            val second = dao.upsert(dao.byId(7)!!.copy(id = 0, title = "[TEST] Line"))
            dao.insertPurchaseLines(listOf(PurchaseLineEntity(7, 7), PurchaseLineEntity(second, 7)))
            assertEquals(listOf(7L, second), dao.purchaseGroup(second).map { it.id })
            dao.delete(7)
            assertNull(dao.anchorOf(second))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom41KeepsTransactionsAndAddsEmptySpendableTables() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-41-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/41.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','NEEDS_REVIEW','Food',100,100,'',1,1)")
            sqlite.version = 41
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(500L, db.transactionDao().byId(7)!!.amountMinor)
            assertTrue(db.spendableDao().observeIncome().first().isEmpty())
            assertTrue(db.spendableDao().observeChoices().first().isEmpty())
            db.spendableDao().addChoice(SpendableChoiceEntity("account:1"))
            assertEquals(listOf("account:1"), db.spendableDao().observeChoices().first())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom40KeepsTransactionsAndAddsEmptyImportTables() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-40-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/40.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,0,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,revision) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','NEEDS_REVIEW','Food',100,100,'',1,1)")
            sqlite.version = 40
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(500L, db.transactionDao().byId(7)!!.amountMinor)
            assertNull(db.transactionDao().observeLatestImportBatch().first())
            assertTrue(db.transactionDao().observeColumnMappings().first().isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom39KeepsBillsAndAddsEmptyRecurringDismissals() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-39-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/39.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO bills(id,name,amountMinor,category,accountId,startsOnDay,repeats,settled,status,detected,sourceApp,captureId,remindedForDay,createdAtMillis) VALUES (3,'[TEST] Water',45000,'Bills',NULL,20000,'MONTHLY',0,'CONFIRMED',0,NULL,NULL,NULL,1000)")
            sqlite.version = 39
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(45_000L, db.billDao().byId(3)!!.amountMinor)
            assertTrue(db.billDao().observeDismissedSuggestions().first().isEmpty())
            db.billDao().dismissSuggestion(RecurringDismissalEntity("[test] water|MONTHLY"))
            db.billDao().dismissSuggestion(RecurringDismissalEntity("[test] water|MONTHLY"))
            assertEquals(listOf("[test] water|MONTHLY"), db.billDao().observeDismissedSuggestions().first())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom37PreservesTransactionAndInitializesRevision() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-37-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/37.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','CASH',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (7,'[TEST] Purchase',500,'PHP','EXPENSE','NEEDS_REVIEW','Other',1000,1000,'',1)")
            sqlite.version = 37
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val row = db.transactionDao().byId(7)!!
            assertEquals(500L, row.amountMinor)
            assertEquals(0L, row.revision)
            db.transactionDao().upsert(row.copy(note = "changed"))
            assertEquals(1L, db.transactionDao().byId(7)!!.revision)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom29AddsEmptyPlannerTablesAndKeepsGoals() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-29-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/29.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO goals(id,name,targetMinor,plan,cadence,remind,paused,createdAtMillis,startedOnDay) VALUES (1,'[TEST] Goal',100000,'BY_CONTRIBUTION','EVERY_PAYDAY',1,0,0,20000)")
            sqlite.version = 29
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals("[TEST] Goal", db.goalDao().byId(1)!!.name)
            val dao = db.plannerDao()
            assertEquals(emptyList(), dao.observeTodos().first())
            assertEquals(emptyList(), dao.observeNotes().first())
            val todoId = dao.upsertTodo(TodoEntity(title = "[TEST] Fuel promo", period = "MONTHLY", kind = "SPEND_COUNT", categoryId = 3,
                accountId = null, targetCount = 5, minEachMinor = 50_000, targetMinor = null, repeats = true, doneForDay = null,
                startedOnDay = 20_000, createdAtMillis = 1000))
            dao.setDone(todoId, 20_001)
            assertEquals(20_001, dao.todo(todoId)!!.doneForDay)
            assertEquals(50_000, dao.todo(todoId)!!.toDomain().minEachMinor)
            dao.upsertNote(NoteEntity(title = "", body = "[TEST] note", pinned = true, createdAtMillis = 1, updatedAtMillis = 2))
            assertEquals("[TEST] note", dao.observeNotes().first().single().body)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom30LeavesTransactionsUntaggedAndStoresATag() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-30-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/30.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Card','[test] card','CARD',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (7,'[TEST] Fuel',60000,'PHP','EXPENSE','CONFIRMED','Transport',1000,1000,'',1)")
            sqlite.version = 30
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.transactionDao()
            val row = dao.byId(7)!!
            assertEquals(null, row.todoId)
            assertEquals(60_000, row.amountMinor)
            dao.upsert(row.copy(todoId = 3))
            assertEquals(3L, dao.byId(7)!!.toDomain().todoId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom33KeepsMerchantRulesAndAddsReconciliation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-33-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/33.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO merchant_rules(id,pattern,`match`,type,categoryId,source,enabled,settled,candidateId,streak,learnedAtMillis,accountId,sourceApp) VALUES (4,'[test] fuel','EXACT','EXPENSE',3,'MANUAL',1,1,NULL,0,NULL,NULL,'')")
            sqlite.version = 33
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val rule = db.transactionDao().merchantRules("EXPENSE").single()
            assertEquals("[test] fuel", rule.pattern)
            assertNull(rule.accountId)
            assertEquals("", rule.sourceApp)
            assertNull(rule.toDomain().sourceApp)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom34KeepsCardStatementsAndAddsReconciliation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-34-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/34.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO card_statements(id,cardAccountId,closingDay,closingBalanceMinor,minimumDueMinor,dueDay) VALUES (1,1,20000,500000,50000,20030)")
            sqlite.version = 34
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver()).addMigrations(*databaseMigrations).build()
        try {
            assertEquals(500000L, db.cardStatementDao().byId(1)!!.closingBalanceMinor)
            db.useReaderConnection { connection ->
                connection.usePrepared("SELECT COUNT(*) FROM reconciliations") { statement ->
                    assertTrue(statement.step())
                    assertEquals(0L, statement.getLong(0))
                }
            }
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun upgradeFrom32KeepsMerchantRulesWithNoAccount() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-32-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/32.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO merchant_rules(id,pattern,`match`,type,categoryId,source,enabled,settled,candidateId,streak,learnedAtMillis) VALUES (4,'[test] fuel','EXACT','EXPENSE',3,'MANUAL',1,1,NULL,0,NULL)")
            sqlite.version = 32
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val rule = db.transactionDao().merchantRules("EXPENSE").single()
            assertEquals("[test] fuel", rule.pattern)
            assertNull(rule.accountId)
            assertEquals("", rule.sourceApp)
            assertNull(rule.toDomain().sourceApp)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom35KeepsBillsAndAddsNoReplacement() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-35-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/35.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Card','[test] card','CARD',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (7,'[TEST] Fuel',60000,'PHP','EXPENSE','CONFIRMED','Transport',1000,1000,'',1)")
            sqlite.execSQL("INSERT INTO bills(id,name,amountMinor,category,accountId,startsOnDay,repeats,settled,status,detected,sourceApp,captureId,remindedForDay,createdAtMillis) VALUES (3,'[TEST] Water',45000,'Bills',1,20000,'MONTHLY',0,'CONFIRMED',0,NULL,NULL,NULL,1000)")
            sqlite.version = 35
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(60_000L, db.transactionDao().byId(7)!!.amountMinor)
            val bill = db.billDao().byId(3)!!
            assertEquals(45_000L, bill.amountMinor)
            assertNull(bill.replacedByDebtId)
            db.billDao().save(bill.copy(replacedByDebtId = 5))
            assertEquals(5L, db.billDao().byId(3)!!.replacedByDebtId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom37KeepsBudgetsCalendarMonthWithReset() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-37-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/37.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO categories(id,name,nameKey,type,archived,budgetMinor,preferencesImported,parentId) VALUES (1,'[TEST] Coffee','[test] coffee','EXPENSE',0,50000,1,NULL)")
            sqlite.execSQL("INSERT INTO budget_groups(id,name,fixedLimitMinor,incomeBasisPoints) VALUES (1,'[TEST] Group',200000,NULL)")
            sqlite.execSQL("INSERT INTO financial_config(id,monthlyCapMinor,plannedIncomeMinor,legacyMonthlyBudgetImported) VALUES (1,300000,NULL,1)")
            sqlite.version = 37
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val category = db.ledgerDao().categoryById(1)!!.toDomain()
            assertEquals(50_000L, category.budgetMinor)
            assertEquals(Rollover(), category.rollover)
            val group = db.ledgerDao().budgetGroups().single().toDomain(emptyList())
            assertEquals(200_000L, group.fixedLimitMinor)
            assertEquals(Rollover(), group.rollover)
            val config = db.ledgerDao().financialConfig().toDomain()
            assertEquals(300_000L, config.monthlyCapMinor)
            assertEquals(BudgetPeriod(), config.period)
            assertEquals(Rollover(), config.capRollover)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom33KeepsLedgerAndAddsEmptyCardStatements() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-33-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/33.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Card','[test] card','CARD',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (7,'[TEST] Fuel',60000,'PHP','EXPENSE','CONFIRMED','Transport',1000,1000,'',1)")
            sqlite.version = 33
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals("[TEST] Card", db.ledgerDao().accounts().single().name)
            assertEquals(60_000L, db.transactionDao().byId(7)!!.amountMinor)
            val dao = db.cardStatementDao()
            assertEquals(emptyList(), dao.observe().first())
            val statement = ph.notifly.domain.model.CardStatement(cardAccountId = 1, closingOn = kotlinx.datetime.LocalDate(2030, 1, 15),
                closingBalanceMinor = 500_000, minimumDueMinor = 50_000, dueOn = kotlinx.datetime.LocalDate(2030, 2, 10))
            val id = dao.save(statement, kotlinx.datetime.LocalDate(2030, 1, 20))
            assertEquals(500_000L, dao.byId(id)!!.closingBalanceMinor)
            assertEquals(1, dao.observe().first().size)
            db.close()
            // @Upsert turns a unique conflict into an update, so check the migrated index with a plain insert.
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
                kotlin.test.assertFailsWith<android.database.sqlite.SQLiteConstraintException> {
                    sqlite.execSQL("INSERT INTO card_statements(cardAccountId,closingDay,closingBalanceMinor,minimumDueMinor,dueDay) " +
                        "VALUES (1,${statement.closingOn.toEpochDays()},1,0,${statement.dueOn.toEpochDays()})")
                }
            }
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom31KeepsTransactionsAndAddsAWorkingMerchantRulesTable() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-31-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/31.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Card','[test] card','CARD',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (7,'[TEST] Fuel',60000,'PHP','EXPENSE','CONFIRMED','Transport',1000,1000,'',1)")
            sqlite.version = 31
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.transactionDao()
            assertEquals(60_000, dao.byId(7)!!.amountMinor)
            assertEquals(emptyList(), dao.merchantRules("EXPENSE"))
            dao.putMerchantRule(MerchantRuleEntity(pattern = "[test] fuel", match = "EXACT", type = "EXPENSE", categoryId = 3,
                source = "MANUAL", enabled = true, settled = true, candidateId = null, streak = 0, learnedAtMillis = null))
            val rule = dao.merchantRules("EXPENSE").single()
            assertEquals("[test] fuel", rule.pattern)
            assertEquals(3L, rule.categoryId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom24AddsEmptyGoalTablesAndKeepsDebts() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-24-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/24.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO debts(id,name,counterparty,direction,kind,principalMinor,totalPayableMinor,paidBeforeMinor,note,createdAtMillis,feeMinor,feeUpfront) VALUES (1,'[TEST] IOU','','I_OWE','OPEN',1000000,1000000,0,'',0,0,0)")
            sqlite.execSQL("INSERT INTO allowed_apps(packageName,label,kind,listening,capturedCount,finance) VALUES ('test.app','[TEST] App','Other',1,3,0)")
            sqlite.version = 24
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals("[TEST] IOU", db.debtDao().byId(1)!!.name)
            val app = db.allowedAppDao().observeAll().first().single()
            assertEquals(null, app.categoryId)
            assertEquals(3, app.capturedCount)
            assertTrue(app.listening)
            assertEquals(emptyList(), db.goalDao().observeGoals().first())
            val goalId = db.goalDao().upsert(GoalEntity(name = "[TEST] Goal", targetMinor = 100_000, plan = "BY_CONTRIBUTION", deadlineDay = null,
                perCadenceMinor = 1_000, cadence = "EVERY_PAYDAY", accountId = null, remind = true, paused = false, remindedForDay = null,
                archivedAtMillis = null, createdAtMillis = 1000, startedOnDay = 20_000))
            db.goalDao().addEntry(GoalEntryEntity(goalId = goalId, kind = ph.notifly.domain.model.GoalEntryKind.SET_ASIDE.name, amountMinor = 5_000,
                onDay = 20_000, reminderDay = 20_000, createdAtMillis = 1000))
            assertEquals(1, db.goalDao().observeEntries().first().size)
            assertEquals(null, db.goalDao().setAsideOnce(GoalEntryEntity(goalId = goalId, kind = ph.notifly.domain.model.GoalEntryKind.SET_ASIDE.name,
                amountMinor = 5_000, onDay = 20_000, reminderDay = 20_000, createdAtMillis = 2000)))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom25AddsGoalImagesThatFollowGoalDeletes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-25-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/25.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.version = 25
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val goalId = db.goalDao().upsert(GoalEntity(name = "[TEST] Goal", targetMinor = 100_000, plan = "BY_CONTRIBUTION", deadlineDay = null,
                perCadenceMinor = 1_000, cadence = "EVERY_PAYDAY", accountId = null, remind = true, paused = false, remindedForDay = null,
                archivedAtMillis = null, createdAtMillis = 1000, startedOnDay = 20_000))
            db.goalDao().upsertImage(GoalImageEntity(goalId = goalId, bytes = byteArrayOf(1, 2, 3), updatedAt = 1000))
            assertContentEquals(byteArrayOf(1, 2, 3), db.goalDao().observeImage(goalId).first())
            db.goalDao().delete(goalId)
            assertEquals(null, db.goalDao().observeImage(goalId).first())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromPreMergeVersion23AddsPinnedWithoutLosingPrimaryApps() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-23-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/22.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("$" + "{TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("$" + "{TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("ALTER TABLE account_apps ADD COLUMN isPrimary INTEGER NOT NULL DEFAULT 0")
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO account_apps(accountId,packageName,isPrimary) VALUES (1,'ph.test.app',1)")
            sqlite.version = 23
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            assertEquals(0L, db.useReaderConnection { it.usePrepared("SELECT pinned FROM accounts WHERE id = 1") { s -> s.step(); s.getLong(0) } })
            assertEquals(true, db.ledgerDao().links().single().isPrimary)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion24KeepsDebtsUnbilledToAnyCard() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-24-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/24.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("$" + "{TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("$" + "{TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO debts(id,name,counterparty,direction,kind,principalMinor,totalPayableMinor,paidBeforeMinor,note,createdAtMillis,feeMinor,feeUpfront) VALUES (1,'[TEST] Loan','','I_OWE','OPEN',500000,500000,100000,'',0,0,0)")
            sqlite.version = 24
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val debt = db.debtDao().byId(1)!!.toDomain()
            assertEquals(null, debt.cardAccountId)
            assertEquals(100_000L, debt.paidBeforeMinor)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion22KeepsLinksAndAccountDefaults() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-22-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/22.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'[TEST] Wallet','[test] wallet','WALLET',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO account_apps(accountId,packageName) VALUES (1,'ph.test.app')")
            sqlite.version = 22
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val dao = db.ledgerDao()
            val pinned = db.useReaderConnection { it.usePrepared("SELECT pinned FROM accounts WHERE id = 1") { s -> s.step(); s.getLong(0) } }
            assertEquals(0L, pinned)
            assertEquals(listOf(false), dao.links().map { it.isPrimary })
            db.allowedAppDao().upsert(AllowedAppEntity("ph.test.app", "[TEST] App", "Wallet", true, 0, true))
            val wallet = dao.accounts().single().toDomain(dao.links())
            val other = dao.saveAccount(ph.notifly.domain.model.Account(name = "[TEST] Savings", type = ph.notifly.domain.model.AccountType.BANK,
                linkedApps = setOf("ph.test.app"), primaryApps = setOf("ph.test.app")))
            dao.saveAccount(wallet.copy(primaryApps = setOf("ph.test.app")))
            val byId = dao.links().associate { it.accountId to it.isPrimary }
            assertEquals(mapOf(1L to true, other to false), byId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion21PreservesRecordsWithNullIdentifiers() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-21-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/21.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'Wallet','wallet','WALLET',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (1,'[TEST] Existing',12345,'PHP','INCOME','CONFIRMED','Other',1000,1000,'',1)")
            sqlite.execSQL("INSERT INTO raw_captures(id,sourceApp,capturedAtMillis,result,reason) VALUES (1,'[TEST] Shop',1000,'UNRECOGNIZED','No amount')")
            sqlite.execSQL("INSERT INTO captured_drafts(id,title,amountMinor,type,occurredAtMillis,sourceApp) VALUES (1,'[TEST] Draft',12345,'INCOME',1000,'[TEST] Shop')")
            sqlite.version = 21
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val transaction = db.transactionDao().byId(1)!!
            assertEquals(12345L, transaction.amountMinor)
            assertEquals("CONFIRMED", transaction.status)
            assertEquals(null, transaction.identifiers)
            assertEquals(null, db.rawCaptureDao().observeLog(null).first().single().identifiers)
            assertEquals(null, db.ledgerDao().drafts().single().identifiers)
            val ids = listOf(ph.notifly.domain.model.NotificationIdentifier(ph.notifly.domain.model.IdentifierType.REFERENCE, "001/AbC"))
            db.transactionDao().upsert(transaction.copy(identifiers = encodeIdentifiers(ids)))
            assertEquals(ids, db.transactionDao().byId(1)!!.toDomain().identifiers)
        } finally { db.close(); context.deleteDatabase(name) }
    }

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
            assertEquals(12_500L, db.ledgerDao().categories().first().budgetMinor)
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
            assertEquals(setOf(10L, 12L), db.transactionDao().pendingChanges().map { it.transactionId }.toSet())
            assertEquals("CONFIRMED", rows.single { it.id == 12L }.status)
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

    @Test fun upgradeFromVersion20ConfirmsReviewTransfersAndQueuesThemForSync() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-20-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/20.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId,toAccountId) VALUES (1,'[TEST] Move',500,'PHP','TRANSFER','NEEDS_REVIEW','Transfer',1000,1000,'',1,2), (2,'[TEST] Coffee',200,'PHP','EXPENSE','NEEDS_REVIEW','Food',2000,2000,'',1,NULL)")
            sqlite.version = 20
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val rows = db.transactionDao().observeAll().first().associateBy { it.id }
            assertEquals("CONFIRMED", rows.getValue(1).status)
            assertEquals("NEEDS_REVIEW", rows.getValue(2).status)
            assertEquals(listOf(1L), db.transactionDao().pendingChanges().map { it.transactionId })
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion19KeepsCategoriesTopLevel() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-19-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/19.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO categories(id,name,nameKey,type,archived,budgetMinor,preferencesImported) VALUES (1,'Food','food','EXPENSE',0,5000,1), (2,'Pay','pay','INCOME',1,NULL,1)")
            sqlite.version = 19
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val categories = db.ledgerDao().categories().associateBy { it.id }
            assertEquals(listOf("Food", "Pay", "Delivery", "Clothing"), categories.values.map { it.name })
            assertEquals(5000L, categories.getValue(1).budgetMinor)
            assertTrue(categories.getValue(2).archived)
            assertTrue(categories.values.all { it.parentId == null })
            val sub = db.ledgerDao().saveCategory(ph.notifly.domain.model.Category(name = "Groceries", type = ph.notifly.domain.model.TransactionType.EXPENSE, parentId = 1))
            assertEquals(1L, db.ledgerDao().categoryById(sub)!!.parentId)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFromVersion18KeepsLinksWholeAndChecksPartialCredits() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-18-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/18.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            sqlite.execSQL("INSERT INTO accounts(id,name,nameKey,type,freeTransfer,balanceMinor,balanceAsOfMillis,archived,preferencesImported,excludedFromBalance) VALUES (1,'Wallet','wallet','WALLET',0,0,0,0,1,0)")
            sqlite.execSQL("INSERT INTO transactions(id,title,amountMinor,currency,type,status,category,occurredAtMillis,createdAtMillis,note,accountId) VALUES (1,'[TEST] Payment',185000,'PHP','EXPENSE','CONFIRMED','Other',1000,1000,'',1), (2,'[TEST] Dinner',600000,'PHP','EXPENSE','CONFIRMED','Food',2000,2000,'',1), (3,'[TEST] Groceries',300000,'PHP','EXPENSE','CONFIRMED','Food',3000,3000,'',1)")
            sqlite.execSQL("INSERT INTO debts(id,name,counterparty,direction,kind,principalMinor,totalPayableMinor,paidBeforeMinor,note,createdAtMillis,feeMinor,feeUpfront) VALUES (1,'[TEST] IOU','','I_OWE','OPEN',1000000,1000000,0,'',0,0,0)")
            sqlite.execSQL("INSERT INTO debt_payments(id,debtId,transactionId,linkedAtMillis) VALUES (1,1,1,0)")
            sqlite.version = 18
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try {
            val debts = db.debtDao()
            assertEquals(null, debts.observePayments().first().single().creditedMinor)
            // A credit must be above zero and within the transaction; all of it is stored as a whole link.
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.link(1, 2, 0, creditedMinor = 0) }
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.link(1, 2, 0, creditedMinor = 600_001) }
            debts.link(1, 2, 0, creditedMinor = 500_000)
            debts.link(1, 3, 0, creditedMinor = 300_000)
            assertEquals(mapOf(1L to null, 2L to 500_000L, 3L to null), debts.observePayments().first().associate { it.transactionId to it.creditedMinor })
            // Changing a credit has the same bounds and works only while the payment is linked.
            debts.setCredit(3, 100_000)
            debts.setCredit(2, 600_000)
            assertEquals(mapOf(1L to null, 2L to null, 3L to 100_000L), debts.observePayments().first().associate { it.transactionId to it.creditedMinor })
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.setCredit(3, 300_001) }
            debts.unlink(3)
            kotlin.test.assertFailsWith<IllegalArgumentException> { debts.setCredit(3, 100_000) }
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

    private fun upgradeFrom28(inserts: List<String>, check: suspend (AppDatabase) -> Unit) = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-28-${System.nanoTime()}.db"
        val schema = JSONObject(java.io.File("schemas/ph.notifly.data.local.AppDatabase/28.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sqlite ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                sqlite.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) sqlite.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            inserts.forEach(sqlite::execSQL)
            sqlite.version = 28
        }
        val db = Room.databaseBuilder<AppDatabase>(context, name).setDriver(AndroidSQLiteDriver())
            .addMigrations(*databaseMigrations).build()
        try { check(db) } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom28AddsDeliveryAndClothingWithoutDuplicatingExistingNames() = upgradeFrom28(listOf(
        "INSERT INTO categories(name,nameKey,type,archived,preferencesImported) VALUES ('Food','food','EXPENSE',0,0)",
        "INSERT INTO categories(name,nameKey,type,archived,preferencesImported) VALUES ('DELIVERY','delivery','EXPENSE',1,1)",
        "INSERT INTO categories(name,nameKey,type,archived,preferencesImported) VALUES ('Clothing','clothing','INCOME',0,0)",
    )) { db ->
        val expense = db.ledgerDao().categories().filter { it.type == "EXPENSE" }
        assertEquals(listOf("Food", "DELIVERY", "Clothing"), expense.map { it.name })
        assertTrue(expense.single { it.nameKey == "delivery" }.archived)
        assertEquals(1, db.ledgerDao().categories().count { it.type == "INCOME" && it.nameKey == "clothing" })
    }

    @Test fun upgradeFrom28LeavesAnUnseededDatabaseForDefaultSeeding() = upgradeFrom28(emptyList()) { db ->
        assertEquals(emptyList(), db.ledgerDao().categories())
    }
}
