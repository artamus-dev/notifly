package ph.notifly.data.local

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupRestoreSyncCredentialTest {
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var credential: File
    private lateinit var legacyCredential: File

    @Before fun setUp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, "backup-credential-${System.nanoTime()}").apply { mkdirs() }
        val noBackup = File(root, "no-backup").apply { mkdirs() }
        val databases = File(root, "databases").apply { mkdirs() }
        context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = noBackup
            override fun getDatabasePath(name: String): File = File(databases, name)
        }
        credential = File(noBackup, "server-connection.v2").apply { writeText("[TEST] credential") }
        legacyCredential = File(noBackup, "server-connection.v1").apply { writeText("[TEST] legacy credential") }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun liveDatabase() = Room.inMemoryDatabaseBuilder<AppDatabase>(context)
        .setDriver(AndroidSQLiteDriver()).build()

    @Test fun successfulReplaceForgetsCredential() {
        assertTrue(AndroidServerSync.isPaired(context))
        val stagedFile = File(context.getDatabasePath("restore-test.db").path).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(AppBackup.replace(context, AppBackup.Staged(stagedFile, "", ph.notifly.domain.model.LedgerSummary(0, 0, null, null)), liveDatabase()))
        assertFalse(credential.exists())
        assertFalse(AndroidServerSync.isPaired(context))
        assertFalse(legacyCredential.exists())
        assertEquals(3, context.getDatabasePath(DATABASE_NAME).length())
    }

    @Test fun failedReplaceKeepsCredential() {
        val missing = File(context.getDatabasePath("restore-missing.db").path)
        assertFalse(AppBackup.replace(context, AppBackup.Staged(missing, "", ph.notifly.domain.model.LedgerSummary(0, 0, null, null)), liveDatabase()))
        assertTrue(credential.exists())
        assertTrue(legacyCredential.exists())
    }
}
