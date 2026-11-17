package ph.notifly.data.local

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Test
import ph.notifly.domain.model.*
import java.io.File
import kotlin.test.*
import kotlin.time.Instant

class ReconciliationBackupTest {
    @Test fun encryptedBackupRoundTripRetainsOriginalEvidenceAndMatches() = runTest {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val root = File(base.cacheDir, "reconciliation-backup-${System.nanoTime()}").apply { mkdirs() }
        val privateFiles = File(root, "private").apply { mkdirs() }
        val databases = File(root, "databases").apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir() = privateFiles
            override fun getCacheDir() = root
            override fun getDatabasePath(name: String) = File(databases, name)
        }
        val password = "[TEST] synthetic backup password".toCharArray()
        val account = Account(1, "[TEST] Wallet", AccountType.WALLET, balanceMinor = 100_000)
        val row = Transaction(1, "[TEST] Entry", 1000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Instant.parse("2026-11-16T01:00:00Z"),
            sourceApp = null, captureId = null, accountId = 1)
        val expected = compareAccount(account, listOf(row), emptyList(), LocalDate(2026, 11, 16),
            TimeZone.of("Asia/Manila"), 99_000, setOf(1)).record
        try {
            val live = getRoomDatabase(Room.databaseBuilder<AppDatabase>(base, context.getDatabasePath(DATABASE_NAME).path), EncryptedDatabase.driver(context))
            try {
                val dao = live.reconciliationDao()
                dao.saveAccount(account)
                dao.upsert(row.toEntity())
                dao.saveReconciliation(expected)
            } finally { live.close() }
            val backup = File(root, "[TEST]-backup.notifly")
            AppBackup.export(context, "", backup.outputStream(), password)
            AppBackup.verify(backup.inputStream(), password)
            val staged = AppBackup.stage(context, backup.inputStream(), password)
            val restored = getRoomDatabase(Room.databaseBuilder<AppDatabase>(base, staged.database.path), EncryptedDatabase.driver(context))
            try {
                assertEquals(expected.copy(id = 1), restored.reconciliationDao().allReconciliations().single().toDomain())
                assertEquals(100_000, restored.ledgerDao().accountById(1)!!.balanceMinor)
            } finally { restored.close() }
        } finally {
            password.fill('\u0000')
            check(root.canonicalPath.startsWith(base.cacheDir.canonicalPath + File.separator))
            root.deleteRecursively()
        }
    }
}
