package ph.notifly.domain.source

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.RawCapture
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * THE platform boundary.
 *
 * Android  — wraps NotificationListenerService.
 * iOS      — has no equivalent API. iOS must supply captures from a bank
 *            aggregator, file import, or manual entry instead.
 *
 * Everything downstream (parser, review workflow, ledger, sync, UI) is shared
 * and must not know which implementation produced a capture.
 */
interface TransactionSource {
    val connection: kotlinx.coroutines.flow.StateFlow<String>
    val id: String
    fun isAvailable(): Boolean
    fun observe(): Flow<RawCapture>
    /** Processes [event], applying any source-app policy before invoking [NotificationEvent.readContent]. */
    suspend fun capture(event: NotificationEvent)
}

data class NotificationEvent(
    val key: String,
    val sourceApp: String,
    val postedAtMillis: Long,
    val readSenderLabels: () -> List<String> = { emptyList() },
    val readContent: () -> NotificationContent,
)

/** Clock skew tolerated before a posted time counts as being in the future. */
private val POSTED_SKEW = 5.minutes

/**
 * When the notification happened: its posted time, so a listener replay after reconnect keeps the original date
 * instead of today's. A missing (not positive) time, or one later than [now] plus a few minutes of clock skew,
 * counts as [now]; a time inside the skew is capped at [now]. This is the platform's posted time, not a bank's posting time.
 */
fun NotificationEvent.occurredAt(now: Instant): Instant =
    if (postedAtMillis <= 0) now else Instant.fromEpochMilliseconds(postedAtMillis).let { if (it > now + POSTED_SKEW) now else minOf(it, now) }

/** [extras] is a dump of every text-like notification field, populated on debug builds only. */
data class NotificationContent(val title: String, val text: String, val extras: Map<String, String> = emptyMap())
