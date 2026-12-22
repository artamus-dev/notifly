package ph.notifly.data.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.nio.ByteBuffer
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ph.notifly.domain.model.ScheduledBackupIssue
import ph.notifly.domain.model.isDue

/**
 * Sets up, runs and turns off scheduled backups; see ADR 0019. Work ignores cancellation because the file
 * write cannot be interrupted: a run that outlives its job is still recorded, and one that dies with the
 * process is cleaned up by [recoverInterrupted].
 */
class ScheduledBackupRunner internal constructor(
    private val context: Context,
    private val preferences: AppPreferences,
    private val save: (file: Uri, preferences: String, password: CharArray) -> Unit,
    private val seal: (ByteArray) -> ByteArray,
    private val open: (ByteArray) -> ByteArray,
    private val holdFolder: (folder: Uri, hold: Boolean) -> Unit,
    private val now: () -> Instant = Clock.System::now,
) {
    /** Takes the opened [database] because export reads its file by path, after any migration has to have run. */
    constructor(context: Context, @Suppress("UNUSED_PARAMETER") database: AppDatabase, preferences: AppPreferences) : this(
        context, preferences,
        save = { file, prefs, password -> AppBackup.save(context, prefs, file, password) },
        seal = { StorageEncryption(context).encrypt(it, PURPOSE) },
        open = { StorageEncryption(context).decrypt(it, PURPOSE) },
        holdFolder = { folder, hold ->
            val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (hold) context.contentResolver.takePersistableUriPermission(folder, access)
            else context.contentResolver.releasePersistableUriPermission(folder, access)
        },
    )

    private val mutex = Mutex()

    /** Keeps a scheduled run from reading the ledger file while [block] replaces it. */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    private suspend fun <T> work(block: suspend () -> T): T = withContext(NonCancellable + Dispatchers.IO) {
        exclusive {
            // Writes happen only under the lock, so a file still marked as being written belongs to a process that died.
            preferences.scheduledBackupPending.first()?.let {
                discard(it)
                preferences.failScheduledBackup(ScheduledBackupIssue.SAVE)
            }
            block()
        }
    }

    /** Turns scheduled backups on, or changes them, only once a first backup in [folder] verifies. Null means it did. */
    suspend fun enable(folder: Uri, password: CharArray): ScheduledBackupIssue? = work {
        val previous = preferences.scheduledBackup.first()?.folder
        try { holdFolder(folder, true) } catch (_: Exception) { return@work ScheduledBackupIssue.FOLDER }
        val issue = try { write(folder, password) { sealPassword(password) } }
            catch (_: Exception) { ScheduledBackupIssue.SAVE }
        val unused = if (issue == null) previous else folder.toString().takeIf { it != previous }
        if (unused != null && unused != preferences.scheduledBackup.first()?.folder) release(unused)
        issue
    }

    suspend fun disable() = work {
        val folder = preferences.scheduledBackup.first()?.folder
        preferences.clearScheduledBackup()
        if (folder != null) release(folder)
    }

    suspend fun runIfDue() = work {
        val schedule = preferences.scheduledBackup.first() ?: return@work
        if (!schedule.isDue(now())) return@work
        val password = try { openPassword(schedule.sealedPassword) }
            catch (_: Exception) { return@work preferences.failScheduledBackup(ScheduledBackupIssue.PASSWORD) }
        val issue = try { write(Uri.parse(schedule.folder), password) { schedule.sealedPassword } }
            finally { password.fill('\u0000') }
        if (issue != null) preferences.failScheduledBackup(issue)
    }

    /** Call at process start so Settings shows a run the last process never finished. */
    suspend fun recoverInterrupted() = work {}

    private suspend fun write(folder: Uri, password: CharArray, sealedPassword: () -> String): ScheduledBackupIssue? {
        val file = try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            checkNotNull(DocumentsContract.createDocument(context.contentResolver, parent, "application/octet-stream",
                "notifly_weekly_backup_${now().epochSeconds}.notifly")).toString()
        } catch (_: Exception) { return ScheduledBackupIssue.FOLDER }
        try {
            preferences.setScheduledBackupPending(file)
            save(Uri.parse(file), preferences.backup(), password)
            preferences.saveScheduledBackup(folder.toString(), sealedPassword(), file, now())
        } catch (_: Exception) {
            discard(file)
            preferences.setScheduledBackupPending(null)
            return ScheduledBackupIssue.SAVE
        }
        // The backup is recorded, so trouble tidying up older files must not turn it into a failure.
        runCatching { prune() }
        return null
    }

    /**
     * Only files known to exist count toward the kept ones. A file is forgotten once it is deleted or known to be
     * gone; one that could not be checked or deleted stays on record for the next run.
     */
    private suspend fun prune() {
        val files = preferences.scheduledBackup.first()?.files.orEmpty()
        val present = files.associateWith(::isPresent)
        // Providers answer alike for a missing file and one out of reach, so trust them only if they see the file just saved.
        if (present[files.firstOrNull()] != true) return
        val extra = files.filter { present[it] == true }.drop(KEPT_FILES).toSet()
        preferences.retainScheduledBackupFiles(files.filter { if (it in extra) !discard(it) else present[it] != false })
    }

    /** Null when the provider failed to answer. */
    private fun isPresent(file: String): Boolean? = runCatching {
        context.contentResolver.query(Uri.parse(file), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.moveToFirst() } ?: false
    }.getOrNull()

    private fun discard(file: String): Boolean =
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(file)) }.getOrDefault(false)

    private fun release(folder: String) { runCatching { holdFolder(Uri.parse(folder), false) } }

    private fun sealPassword(password: CharArray): String {
        val bytes = ByteBuffer.allocate(password.size * 2).apply { asCharBuffer().put(password) }.array()
        return try { Base64.encode(seal(bytes)) } finally { bytes.fill(0) }
    }

    private fun openPassword(sealed: String): CharArray {
        val bytes = open(Base64.decode(sealed))
        return try { CharArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).asCharBuffer().get(it) } } finally { bytes.fill(0) }
    }

    private companion object {
        const val PURPOSE = "scheduled-backup"
        const val KEPT_FILES = 3
    }
}
