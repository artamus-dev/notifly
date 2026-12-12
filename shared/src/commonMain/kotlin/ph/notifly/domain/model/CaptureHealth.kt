package ph.notifly.domain.model

import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** [ACTION] is a verified problem with a fix; [INFO] is context that never claims capture has failed. */
enum class HealthState { OK, ACTION, INFO }

data class HealthCheck(val title: String, val detail: String, val state: HealthState)

/** Prefix [ph.notifly.domain.source.TransactionSource.connection] uses once a storage failure stopped a capture. */
const val CAPTURE_FAILED_PREFIX = "Capture failed"

/**
 * Capture checks from state Notifly can verify. Android shows only whether access is enabled, whether the listener is bound
 * and when the last allowed alert arrived; a quiet log or a bound-less listener is context, never proof of missed alerts.
 * Manufacturer sleep lists cannot be read, so they are not a check.
 */
fun captureHealthChecks(
    access: Boolean,
    connection: String,
    batteryExempt: Boolean,
    notificationsAllowed: Boolean,
    listeningApps: Int,
    lastCapturedAt: Instant?,
    now: Instant,
): List<HealthCheck> = buildList {
    add(if (access) HealthCheck("Notification access", "On. Android lists Notifly as a notification listener.", HealthState.OK)
        else HealthCheck("Notification access", "Off. Alerts can't become drafts until you turn it on. Manual entry still works.", HealthState.ACTION))
    if (access) add(when {
        connection.startsWith(CAPTURE_FAILED_PREFIX) -> HealthCheck("Listener", connection, HealthState.ACTION)
        connection == "Connected" -> HealthCheck("Listener", "Connected.", HealthState.OK)
        else -> HealthCheck("Listener", "Not connected right now. Android reconnects it on its own, so this alone doesn't mean alerts were missed.", HealthState.INFO)
    })
    add(if (listeningApps > 0) HealthCheck("Allowed apps", "$listeningApps ${if (listeningApps == 1) "app" else "apps"} can provide payment alerts.", HealthState.OK)
        else HealthCheck("Allowed apps", "No app is allowed, so no alert is read. Choose the apps you pay with.", HealthState.ACTION))
    add(HealthCheck("Last capture",
        if (lastCapturedAt == null) "Nothing captured yet. Quiet stretches are normal; Notifly can't tell a quiet phone from a missed alert."
        else "${agoLabel(now - lastCapturedAt)}. Quiet stretches are normal; Notifly can't tell a quiet phone from a missed alert.", HealthState.INFO))
    add(if (batteryExempt) HealthCheck("Battery", "Android lets Notifly run without battery limits.", HealthState.OK)
        else HealthCheck("Battery", "Android may still limit Notifly in the background. Allowing background use is recommended.", HealthState.INFO))
    add(if (notificationsAllowed) HealthCheck("Alerts from Notifly", "Allowed, so Notifly can tell you if capture access is lost.", HealthState.OK)
        else HealthCheck("Alerts from Notifly", "Blocked, so Notifly can't tell you if capture access is lost. Allow notifications in Android settings.", HealthState.ACTION))
}

/** "Last alert 5 minutes ago"; a time in the future counts as just now. */
internal fun agoLabel(elapsed: kotlin.time.Duration): String {
    fun unit(n: Long, word: String) = "Last alert $n $word${if (n == 1L) "" else "s"} ago"
    return when {
        elapsed < 1.minutes -> "Last alert just now"
        elapsed < 1.hours -> unit(elapsed.inWholeMinutes, "minute")
        elapsed < 1.days -> unit(elapsed.inWholeHours, "hour")
        else -> unit(elapsed.inWholeDays, "day")
    }
}
