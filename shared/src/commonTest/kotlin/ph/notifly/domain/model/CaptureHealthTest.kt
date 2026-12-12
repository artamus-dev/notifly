package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.fromEpochMilliseconds(1_000_000_000_000)

private fun checks(
    access: Boolean = true, connection: String = "Connected", battery: Boolean = true, notifications: Boolean = true,
    apps: Int = 2, last: Instant? = NOW - 3.hours,
) = captureHealthChecks(access, connection, battery, notifications, apps, last, NOW).associateBy { it.title }

class CaptureHealthTest {
    @Test fun healthySetupHasNoAction() {
        assertEquals(emptyList(), checks().values.filter { it.state == HealthState.ACTION })
    }

    @Test fun quietHistoryNeverClaimsFailure() {
        assertEquals(HealthState.INFO, checks(last = null).getValue("Last capture").state)
        assertEquals(HealthState.INFO, checks(last = NOW - 400.hours).getValue("Last capture").state)
    }

    @Test fun disconnectedListenerIsContextOnly() {
        assertEquals(HealthState.INFO, checks(connection = "Disconnected").getValue("Listener").state)
    }

    @Test fun storageFailureIsAnAction() {
        assertEquals(HealthState.ACTION, checks(connection = "Capture failed — check device storage, then reconnect").getValue("Listener").state)
    }

    @Test fun missingAccessHidesListenerCheck() {
        val all = checks(access = false)
        assertEquals(HealthState.ACTION, all.getValue("Notification access").state)
        assertEquals(false, "Listener" in all)
    }

    @Test fun unrelatedGapsAreActions() {
        assertEquals(HealthState.ACTION, checks(apps = 0).getValue("Allowed apps").state)
        assertEquals(HealthState.ACTION, checks(notifications = false).getValue("Alerts from Notifly").state)
        assertEquals(HealthState.INFO, checks(battery = false).getValue("Battery").state)
    }

    @Test fun agoLabelPicksUnitAndPlural() {
        assertEquals("Last alert just now", agoLabel(30.seconds))
        assertEquals("Last alert just now", agoLabel((-5).hours))
        assertEquals("Last alert 1 hour ago", agoLabel(1.hours))
        assertEquals("Last alert 2 days ago", agoLabel(48.hours))
    }
}
