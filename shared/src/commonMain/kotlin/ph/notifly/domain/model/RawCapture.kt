package ph.notifly.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

enum class CaptureResult { PARSED, NEEDS_REVIEW, UNRECOGNIZED, IGNORED, BILL, STATEMENT }

/**
 * One notification as it arrived, plus what the parser made of it.
 * Backs the in-app notification log (Settings → Troubleshooting).
 *
 * PRIVACY: [body] is sensitive. It is written only when the user has
 * "Keep raw text on device" enabled, is purged after the chosen retention time, and must never be attached to
 * a sync payload or a log statement. [extras] follows the same rules.
 */
data class RawCapture(
    val id: Long = 0,
    val sourceApp: String,
    val capturedAt: Instant,
    val body: String?,              // null once redacted or purged
    val result: CaptureResult,
    val matchedAmount: String? = null,
    val matchedDirection: String? = null,
    val reason: String,             // plain language, shown to the user
    val fingerprint: String? = null,
    val extras: Map<String, String> = emptyMap(), // debug builds only
    val identifiers: List<NotificationIdentifier>? = null,
) {
    /**
     * Whole days, rounded up, until the kept [body] is removed after [retentionDays], or null when no text was kept or
     * removal is further off than [expiryNoticeDays]. Zero means it goes at the next cleanup.
     */
    fun expiringInDays(now: Instant, retentionDays: Int): Int? {
        if (body.isNullOrBlank()) return null
        val left = capturedAt + retentionDays.days - now
        if (left > expiryNoticeDays(retentionDays).days) return null
        if (left <= Duration.ZERO) return 0
        val whole = left.inWholeDays.toInt()
        return if (left > whole.days) whole + 1 else whole
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 30
        val RETENTION_CHOICES = listOf(7, 14, 30, 60, 90)
        /** Warn in the last quarter of the retention time, for at most a week, so a short setting does not mark every row. */
        fun expiryNoticeDays(retentionDays: Int) = ((retentionDays + 3) / 4).coerceAtMost(7)
    }
}
