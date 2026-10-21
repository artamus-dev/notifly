package ph.notifly.data.diagnostics

import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryLogLevel
import io.sentry.SentryMetricsEvent
import io.sentry.SentryLogEventAttributeValue
import io.sentry.protocol.SentryId
import io.sentry.protocol.SentryException
import io.sentry.protocol.Message
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import ph.notifly.domain.diagnostics.parseMetricReason
import ph.notifly.domain.diagnostics.TransactionMetricReason

class CrashReportingTest {
    @After fun resetConsent() {
        CrashReporting.transmitting = false
        CrashReporting.usageTransmitting = false
    }

    @Test fun usageAndCrashConsentAreIndependent() {
        val event = eventWith(RuntimeException("private message"))
        val metric = SentryMetricsEvent(SentryId.EMPTY_ID, 0.0, "notification.parsed", "counter", 1.0)
        CrashReporting.transmitting = true
        CrashReporting.usageTransmitting = false
        assertEquals(event, beforeSend(event))
        assertNull(beforeSendMetric(metric))
        CrashReporting.transmitting = false
        CrashReporting.usageTransmitting = true
        assertNull(beforeSend(event))
        assertEquals(metric, beforeSendMetric(metric))
    }

    @Test fun performancePayloadsAreDroppedEvenWhenReportingIsEnabled() {
        val options = io.sentry.SentryOptions()
        disablePerformancePayloads(options)
        assertEquals(0.0, options.tracesSampleRate)
        for (enabled in listOf(false, true)) {
            CrashReporting.transmitting = enabled
            CrashReporting.usageTransmitting = enabled
            assertNull(options.beforeSendTransaction!!.execute(io.sentry.protocol.SentryTransaction("[TEST] private span", 0.0, 1.0, emptyList(), emptyMap(), io.sentry.protocol.TransactionInfo("custom")), io.sentry.Hint()))
        }
    }

    private fun sentryExceptionFor(throwable: Throwable) = SentryException().apply {
        type = throwable::class.simpleName
        value = throwable.message
        stacktrace = io.sentry.protocol.SentryStackTrace().apply {
            frames = listOf(io.sentry.protocol.SentryStackFrame())
        }
    }

    private fun eventWith(throwable: Throwable): SentryEvent {
        val event = SentryEvent(throwable)
        event.exceptions = listOf(sentryExceptionFor(throwable))
        return event
    }

    @Test fun scrubDropsMessageKeepsTypeAndStack() {
        val notificationBody = "GCash: You received PHP 500.00 from JUAN D"
        val throwable = NumberFormatException("For input string: \"$notificationBody\"")
        val event = eventWith(throwable)

        val scrubbed = scrub(event)

        assertNull(scrubbed.exceptions!![0].value)
        assertEquals("NumberFormatException", scrubbed.exceptions!![0].type)
        assertEquals(1, scrubbed.exceptions!![0].stacktrace!!.frames!!.size)
    }

    @Test fun scrubDropsMessageOnEveryChainedException() {
        val notificationBody = "GCash: You received PHP 500.00 from JUAN D"
        val cause = NumberFormatException(notificationBody)
        val throwable = IllegalStateException("capture failed", cause)
        val event = SentryEvent(throwable)
        event.exceptions = listOf(sentryExceptionFor(cause), sentryExceptionFor(throwable))

        val scrubbed = scrub(event)

        assertNull(scrubbed.exceptions!![0].value)
        assertNull(scrubbed.exceptions!![1].value)
    }

    @Test fun scrubDropsBreadcrumbs() {
        val event = SentryEvent()
        event.breadcrumbs = mutableListOf(Breadcrumb().apply { message = "user tapped GCash — PHP 500.00" })

        val scrubbed = scrub(event)

        assertNull(scrubbed.breadcrumbs)
    }

    @Test fun scrubDropsTopLevelMessage() {
        val event = SentryEvent()
        event.message = Message().apply { formatted = "notification content should not appear here" }

        val scrubbed = scrub(event)

        assertNull(scrubbed.message)
    }

    @Test fun beforeSendGatedOnTransmitting() {
        val event = eventWith(RuntimeException("boom"))

        CrashReporting.transmitting = false
        assertNull(beforeSend(event))

        CrashReporting.transmitting = true
        val result = beforeSend(event)
        assertEquals("RuntimeException", result!!.exceptions!![0].type)
        assertNull(result.exceptions!![0].value)
    }

    @Test fun beforeSendLogAllowsOnlyFixedDiagnosticMessage() {
        CrashReporting.usageTransmitting = true
        val safeLog = SentryLogEvent(SentryId.EMPTY_ID, 0.0, "Error reported", SentryLogLevel.INFO)
        val privateLog = SentryLogEvent(
            SentryId.EMPTY_ID,
            0.0,
            "GCash: You received PHP 500.00 from JUAN D",
            SentryLogLevel.INFO,
        )

        assertEquals(safeLog, beforeSendLog(safeLog))
        assertNull(beforeSendLog(privateLog))

        CrashReporting.usageTransmitting = false
        assertNull(beforeSendLog(safeLog))
    }
    @Test fun beforeSendMetricKeepsOnlyApprovedDimensions() {
        CrashReporting.usageTransmitting = true
        val metric = SentryMetricsEvent(SentryId.EMPTY_ID, 0.0, "notification.parsed", "counter", 1.0).apply {
            attributes = mapOf(
                "reason" to SentryLogEventAttributeValue("string", "clean_match"),
                "direction" to SentryLogEventAttributeValue("string", "expense"),
                "source_app" to SentryLogEventAttributeValue("string", "com.example.wallet"),
                "user.id" to SentryLogEventAttributeValue("string", "installation-id"),
                "server.address" to SentryLogEventAttributeValue("string", "device-name"),
                "merchant" to SentryLogEventAttributeValue("string", "private merchant"),
            )
        }

        val filtered = beforeSendMetric(metric)!!

        assertEquals(setOf("reason", "direction", "source_app"), filtered.attributes!!.keys)
        CrashReporting.usageTransmitting = false
        assertNull(beforeSendMetric(metric))
    }

    @Test fun parseReasonUsesOnlyFixedCategories() {
        assertEquals(TransactionMetricReason.LIKELY_TRANSFER, parseMetricReason("Mentions Jane Doe at BDO."))
        assertEquals(TransactionMetricReason.OTHER, parseMetricReason("Raw private notification text"))
    }
}
