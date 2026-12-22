package ph.notifly.domain.model

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Why there is no current scheduled backup. [LATE] is derived: Android has not run one in time. */
enum class ScheduledBackupIssue { FOLDER, PASSWORD, SAVE, LATE }

/**
 * Weekly backups to a chosen [folder]; it exists only while they are on.
 * [sealedPassword] is readable only through this device's key. [files] lists the verified files this
 * installation created there, newest first.
 */
data class ScheduledBackup(
    val folder: String,
    val sealedPassword: String,
    val lastSavedAt: Instant,
    val files: List<String> = emptyList(),
    val issue: ScheduledBackupIssue? = null,
)

/** A failed run is due again at once; a last run in the future means the clock was set back. */
fun ScheduledBackup.isDue(now: Instant): Boolean = issue != null || lastSavedAt > now || now - lastSavedAt >= 7.days

/** The daily check may land just short of a week and Android may defer it, so a run is late only after ten days. */
fun ScheduledBackup.problem(now: Instant): ScheduledBackupIssue? =
    issue ?: ScheduledBackupIssue.LATE.takeIf { now - lastSavedAt >= 10.days }
