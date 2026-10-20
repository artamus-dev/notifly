package ph.notifly.data.diagnostics

import android.app.Application
import io.sentry.ITransaction
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryMetricsEvent
import io.sentry.metrics.SentryMetricsParameters
import io.sentry.android.core.SentryAndroid
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.diagnostics.TransactionMetrics
import ph.notifly.domain.model.TransactionType

internal fun scrub(event: SentryEvent): SentryEvent {
    event.exceptions?.forEach { it.value = null }
    event.message = null
    event.breadcrumbs = null
    return event
}

internal fun beforeSend(event: SentryEvent): SentryEvent? = if (CrashReporting.transmitting) scrub(event) else null

internal fun beforeSendLog(log: SentryLogEvent): SentryLogEvent? =
    if (CrashReporting.transmitting && log.body == "Error reported") log else null

internal fun beforeSendMetric(metric: SentryMetricsEvent): SentryMetricsEvent? =
    if (!CrashReporting.transmitting) null else {
        metric.attributes = metric.attributes?.filterKeys { it in SAFE_METRIC_ATTRIBUTES }
        metric
    }

private val SAFE_METRIC_ATTRIBUTES = setOf("reason", "direction", "source_app")

internal fun disablePerformancePayloads(options: io.sentry.SentryOptions) {
    options.tracesSampleRate = 0.0
    options.setBeforeSendTransaction { _, _ -> null }
}

object CrashReporting {
    @Volatile
    var transmitting = false

    @Volatile
    private var initialized = false

    @Synchronized
    fun setEnabled(enabled: Boolean, app: Application, dsn: String) {
        if (!enabled || dsn.isBlank()) {
            transmitting = false
            if (initialized) {
                Sentry.close()
                initialized = false
            }
            return
        }
        transmitting = true
        if (!initialized) {
            SentryAndroid.init(app) { o ->
                o.dsn = dsn
                o.isSendDefaultPii = false
                o.isAttachScreenshot = false
                o.isAttachViewHierarchy = false
                o.sessionReplay.sessionSampleRate = 0.0
                o.sessionReplay.onErrorSampleRate = 0.0
                o.logs.isEnabled = true
                disablePerformancePayloads(o)
                o.metrics.isEnabled = true
                o.setBeforeSend { event, _ -> beforeSend(event) }
                o.logs.beforeSend = { log -> beforeSendLog(log) }
                o.metrics.beforeSend = { metric, _ -> beforeSendMetric(metric) }
            }
            initialized = true
        }
    }

    fun <T> trace(name: String, block: () -> T): T {
        if (!transmitting) return block()
        val transaction: ITransaction = Sentry.startTransaction(name, "app.operation")
        return try {
            block()
        } finally {
            transaction.finish()
        }
    }

    fun log(message: String) {
        if (transmitting) Sentry.logger().info(message)
    }

    fun count(metric: String) {
        if (transmitting) Sentry.metrics().count(metric, 1.0)
    }
}

class SentryErrorReporter : ErrorReporter {
    override fun report(throwable: Throwable, site: ErrorSite) {
        CrashReporting.trace("error.report") {
            CrashReporting.log("Error reported")
            CrashReporting.count("errors.reported")
            Sentry.captureException(throwable) { it.setTag("site", site.name) }
        }
    }
}

class SentryTransactionMetrics : TransactionMetrics {
    override fun record(
        event: TransactionMetricEvent,
        sourceApp: String?,
        direction: TransactionType?,
        reason: TransactionMetricReason,
    ) {
        if (!CrashReporting.transmitting) return
        val attributes = buildMap<String, Any> {
            put("reason", reason.name.lowercase())
            put("source_app", sourceApp?.takeIf(::isPackageName) ?: "manual")
            direction?.let { put("direction", it.name.lowercase()) }
        }
        runCatching {
            Sentry.metrics().count(event.metricName, 1.0, null, SentryMetricsParameters.create(attributes))
        }
    }

    private fun isPackageName(value: String) = value.length <= 255 &&
        Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+").matches(value)
}
