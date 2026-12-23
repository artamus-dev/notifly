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
 * "Keep raw text on device" enabled, is purged after [RETENTION_HOURS], and must never be attached to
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
     * Whole days, rounded up, until this entry may be purged, or null while more than [EXPIRY_NOTICE_DAYS] remain.
     * Zero means it is already past retention and goes at the next cleanup.
     */
    fun expiringInDays(now: Instant): Int? {
        val left = capturedAt + RETENTION_DAYS.days - now
        if (left > EXPIRY_NOTICE_DAYS.days) return null
        if (left <= Duration.ZERO) return 0
        val whole = left.inWholeDays.toInt()
        return if (left > whole.days) whole + 1 else whole
    }

    companion object {
        const val RETENTION_DAYS = 30
        const val RETENTION_HOURS = 24 * RETENTION_DAYS
        /** How long before removal the review screens and the log reminder start warning. */
        const val EXPIRY_NOTICE_DAYS = 7
    }
}
