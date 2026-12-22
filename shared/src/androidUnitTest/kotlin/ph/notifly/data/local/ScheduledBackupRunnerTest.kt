package ph.notifly.data.local

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.domain.model.ScheduledBackupIssue
import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScheduledBackupRunnerTest {
    class Folder : ContentProvider() {
        val files = mutableSetOf<String>()
        var gone = false
        var refuseDelete = false
        var unreadable: String? = null
        private var next = 0
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            if (gone) throw SecurityException("[TEST] access revoked")
            return when (method) {
                "android:createDocument" -> {
                    val id = "file${next++}".also(files::add)
                    val parent = extras!!.getParcelable("uri", Uri::class.java)!!
                    Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(parent, id)) }
                }
                "android:deleteDocument" -> {
                    if (refuseDelete) throw UnsupportedOperationException()
                    val file = extras!!.getParcelable("uri", Uri::class.java)!!
                    files -= DocumentsContract.getDocumentId(file)
                    Bundle()
                }
                else -> error(method)
            }
        }
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
            val id = DocumentsContract.getDocumentId(uri)
            check(id != unreadable) { "[TEST] provider error" }
            return MatrixCursor(arrayOf("document_id")).apply { if (id in files) addRow(arrayOf(id)) }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    private val state = MutableStateFlow(emptyPreferences())
    private val preferences = AppPreferences(object : DataStore<Preferences> {
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private lateinit var folder: Folder
    private val tree = DocumentsContract.buildTreeDocumentUri("test.folder", "root")
    private val password = "[TEST] weekly pässword".toCharArray()
    private var now = Instant.parse("2026-11-17T04:00:00Z")
    private var saveFails = false
    private var keyLost = false
    private val used = mutableListOf<String>()
    private val held = mutableSetOf<Uri>()
    private val runner = ScheduledBackupRunner(ApplicationProvider.getApplicationContext(), preferences,
        save = { _, _, secret -> used += String(secret); check(!saveFails) },
        seal = { bytes -> ByteArray(bytes.size) { (bytes[it].toInt() xor 90).toByte() } },
        open = { bytes -> check(!keyLost); ByteArray(bytes.size) { (bytes[it].toInt() xor 90).toByte() } },
        holdFolder = { uri, hold -> if (hold) held += uri else held -= uri },
        now = { now })

    @Before fun setup() { folder = Robolectric.buildContentProvider(Folder::class.java).create("test.folder").get() }

    private suspend fun schedule() = preferences.scheduledBackup.first()

    @Test fun weeklyRunsUseTheStoredPasswordAndKeepThreeOfOnlyItsOwnFiles() = runBlocking {
        folder.files += "manual backup"
        assertNull(runner.enable(tree, password))
        assertEquals(now, preferences.lastBackup.first())
        now += 6.days
        runner.runIfDue()
        assertEquals(1, used.size)
        repeat(4) { now += 7.days; runner.runIfDue() }
        assertEquals(List(5) { String(password) }, used)
        assertEquals(setOf("manual backup", "file2", "file3", "file4"), folder.files)
        assertEquals(3, schedule()!!.files.size)
        assertEquals(now, preferences.lastBackup.first())
    }

    @Test fun failedRunNeverAdvancesBackupAgeAndIsTriedAgain() = runBlocking {
        runner.enable(tree, password)
        val saved = now
        now += 7.days
        saveFails = true
        runner.runIfDue()
        assertEquals(ScheduledBackupIssue.SAVE, schedule()!!.issue)
        assertEquals(saved, preferences.lastBackup.first())
        assertEquals(setOf("file0"), folder.files)
        assertNull(preferences.scheduledBackupPending.first())
        now += 1.days
        saveFails = false
        runner.runIfDue()
        assertNull(schedule()!!.issue)
        assertEquals(now, preferences.lastBackup.first())
    }

    @Test fun revokedFolderAndUnreadablePasswordAreDistinctFailuresThatWriteNothing() = runBlocking {
        runner.enable(tree, password)
        val saved = now
        now += 7.days
        folder.gone = true
        runner.runIfDue()
        assertEquals(ScheduledBackupIssue.FOLDER, schedule()!!.issue)
        folder.gone = false
        keyLost = true
        runner.runIfDue()
        assertEquals(ScheduledBackupIssue.PASSWORD, schedule()!!.issue)
        assertEquals(setOf("file0"), folder.files)
        assertEquals(saved, preferences.lastBackup.first())
    }

    @Test fun refusedCleanupDoesNotFailTheBackup() = runBlocking {
        runner.enable(tree, password)
        folder.refuseDelete = true
        repeat(4) { now += 7.days; runner.runIfDue() }
        assertNull(schedule()!!.issue)
        assertEquals(now, preferences.lastBackup.first())
        assertEquals(5, folder.files.size)
        folder.refuseDelete = false
        now += 7.days
        runner.runIfDue()
        assertEquals(setOf("file3", "file4", "file5"), folder.files)
        assertEquals(3, schedule()!!.files.size)
    }

    @Test fun aFileThatCouldNotBeCheckedIsCleanedUpLater() = runBlocking {
        runner.enable(tree, password)
        folder.unreadable = "file0"
        repeat(3) { now += 7.days; runner.runIfDue() }
        assertEquals(setOf("file0", "file1", "file2", "file3"), folder.files)
        folder.unreadable = null
        now += 7.days
        runner.runIfDue()
        assertEquals(setOf("file2", "file3", "file4"), folder.files)
    }

    @Test fun aFileThePersonDeletedDoesNotPushOutOneThatExists() = runBlocking {
        runner.enable(tree, password)
        repeat(2) { now += 7.days; runner.runIfDue() }
        folder.files -= "file1"
        now += 7.days
        runner.runIfDue()
        assertEquals(setOf("file0", "file2", "file3"), folder.files)
    }

    @Test fun runCutShortIsRemovedAndShown() = runBlocking {
        runner.enable(tree, password)
        folder.files += "partial"
        preferences.setScheduledBackupPending(DocumentsContract.buildDocumentUriUsingTree(tree, "partial").toString())
        runner.recoverInterrupted()
        assertEquals(setOf("file0"), folder.files)
        assertEquals(ScheduledBackupIssue.SAVE, schedule()!!.issue)
        assertNull(preferences.scheduledBackupPending.first())
    }

    @Test fun failedSetupChangesNothing() = runBlocking {
        saveFails = true
        assertEquals(ScheduledBackupIssue.SAVE, runner.enable(tree, password))
        assertNull(schedule())
        assertNull(preferences.lastBackup.first())
        assertTrue(held.isEmpty() && folder.files.isEmpty())

        saveFails = false
        runner.enable(tree, password)
        val before = schedule()
        saveFails = true
        val other = DocumentsContract.buildTreeDocumentUri("test.folder", "other")
        assertEquals(ScheduledBackupIssue.SAVE, runner.enable(other, password))
        assertEquals(ScheduledBackupIssue.SAVE, runner.enable(tree, password))
        assertEquals(before, schedule())
        assertEquals(setOf(tree), held)

        saveFails = false
        assertNull(runner.enable(other, password))
        assertEquals(setOf(other), held)
        assertEquals(1, schedule()!!.files.size)
    }

    @Test fun turningOffErasesThePasswordAndKeepsSavedFiles() = runBlocking {
        runner.enable(tree, password)
        assertTrue(state.value.asMap().keys.any { it.name == "scheduled_backup_password" })
        runner.disable()
        assertNull(schedule())
        assertTrue(state.value.asMap().keys.none { "scheduled_backup" in it.name })
        assertTrue(held.isEmpty())
        assertEquals(setOf("file0"), folder.files)
        assertEquals(now, preferences.lastBackup.first())
        now += 30.days
        runner.runIfDue()
        assertEquals(1, used.size)
    }
}
