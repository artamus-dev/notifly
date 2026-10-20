package ph.notifly.data.diagnostics

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.sentry.Sentry
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPInputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.model.TransactionType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class TelemetryForwardingTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val envelopes = CopyOnWriteArrayList<String>()
    private val dsn get() = "http://test@127.0.0.1:${server.address.port}/1"

    @Before fun startReceiver() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { request ->
            val body = if (request.requestHeaders.getFirst("Content-Encoding") == "gzip")
                GZIPInputStream(request.requestBody) else request.requestBody
            envelopes.add(body.bufferedReader().use { it.readText() })
            request.sendResponseHeaders(200, 2)
            request.responseBody.use { it.write("{}".toByteArray()) }
        }
        server.start()
    }

    @After fun stopReceiver() {
        CrashReporting.setEnabled(false, app, dsn, false)
        server.stop(0)
    }

    private fun record() {
        SentryTransactionMetrics().record(TransactionMetricEvent.PARSED, "com.example.wallet",
            TransactionType.EXPENSE, TransactionMetricReason.OTHER)
        Sentry.flush(5_000)
    }

    @Test fun usageOptInForwardsOnlyApprovedMetricFieldsAndOptOutStopsIt() {
        CrashReporting.setEnabled(false, app, dsn, false)
        record()
        assertTrue(envelopes.isEmpty())

        CrashReporting.setEnabled(false, app, dsn, true)
        record()
        assertTrue("No metric reached the local receiver: $envelopes",
            envelopes.any { it.contains("notification.parsed") && it.contains("com.example.wallet") })
        val metric = envelopes.first { it.contains("notification.parsed") }
        assertTrue(metric.contains("expense"))
        assertFalse(metric.contains("merchant"))
        assertFalse(CrashReporting.transmitting)

        CrashReporting.setEnabled(true, app, dsn, false)
        envelopes.clear()
        record()
        assertFalse("Crash consent must not forward usage metrics",
            envelopes.any { it.contains("notification.parsed") })
        assertFalse(CrashReporting.usageTransmitting)
    }

    @Test fun blankDsnDisablesBothConsents() {
        CrashReporting.setEnabled(true, app, "", true)
        assertFalse(CrashReporting.transmitting)
        assertFalse(CrashReporting.usageTransmitting)
        record()
        assertTrue(envelopes.isEmpty())
    }

    @Test fun bugReportRequiresCrashConsentAndLinksFeedbackToScrubbedEvent() {
        CrashReporting.setEnabled(false, app, dsn, true)
        assertFalse(CrashReporting.captureBugReport("[TEST] Not consented"))
        Sentry.flush(5_000)
        assertFalse(envelopes.any { it.contains("Not consented") })

        CrashReporting.setEnabled(true, app, dsn, false)
        assertFalse(CrashReporting.captureBugReport("   "))
        assertFalse(CrashReporting.captureBugReport("x".repeat(4097)))
        Sentry.addBreadcrumb("[TEST] private notification")
        assertTrue(CrashReporting.captureBugReport("[TEST] Settings does not open"))
        Sentry.flush(5_000)
        val feedback = envelopes.first { it.contains("[TEST] Settings does not open") }
        val associatedId = Regex("\"associated_event_id\":\"([^\"]+)\"").find(feedback)!!.groupValues[1]
        assertTrue(envelopes.any { it.contains("\"event_id\":\"$associatedId\"") && it.contains("user-bug-report") })
        assertFalse(envelopes.any { it.contains("[TEST] private notification") })

        CrashReporting.setEnabled(false, app, dsn, true)
        assertFalse(CrashReporting.captureBugReport("[TEST] Disabled again"))
    }
}
