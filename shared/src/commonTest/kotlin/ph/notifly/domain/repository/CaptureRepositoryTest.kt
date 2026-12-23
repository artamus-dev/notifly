package ph.notifly.domain.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

/**
 * Tests for [FakeCaptureRepository], exercising the contract
 * that the real [CaptureRepositoryImpl] must also satisfy.
 */
class CaptureRepositoryTest {

    private fun capture(
        body: String? = "You received PHP 1,000.00 from TEST.",
        result: CaptureResult = CaptureResult.PARSED,
        capturedAt: Instant = Instant.fromEpochMilliseconds(1_700_000_000_000),
    ) = RawCapture(
        sourceApp = "com.test.app",
        capturedAt = capturedAt,
        body = body,
        result = result,
        matchedAmount = "PHP 1,000.00",
        matchedDirection = "received",
        reason = "Test capture",
    )

    @Test
    fun `duplicate parsed captures never write another transaction`() = runTest {
        val repo = FakeCaptureRepository()
        val captured = capture().copy(fingerprint = "[TEST] duplicate")
        val transaction = Transaction(title = "[TEST] Income", amountMinor = 100_000,
            type = TransactionType.INCOME, status = TransactionStatus.NEEDS_REVIEW,
            category = "Other", occurredAt = captured.capturedAt, sourceApp = captured.sourceApp,
            captureId = null, accountId = 1)
        val id = repo.recordParsed(captured, transaction)

        assertTrue(id > 0)
        assertEquals(-1L, repo.recordParsed(captured, transaction))
        assertEquals(1, repo.observeLog().first().size)
        assertEquals(id, repo.transactions.observeAll().first().single().captureId)

        repo.clearLog()
        assertEquals(-1L, repo.recordParsed(captured, transaction))
        assertTrue(repo.observeLog().first().isEmpty())
        assertEquals(id, repo.transactions.observeAll().first().single().captureId)
    }

    @Test
    fun `redactBodies blanks all bodies`() = runTest {
        val repo = FakeCaptureRepository()
        repo.record(capture(body = "sensitive text 1"))
        repo.record(capture(body = "sensitive text 2"))

        repo.redactBodies()

        val all = repo.observeLog().first()
        assertEquals(2, all.size)
        all.forEach { assertNull(it.body) }
    }

    @Test
    fun `purgeExpired drops captures older than the retention time`() = runTest {
        val now = Instant.fromEpochMilliseconds(1_700_100_000_000)
        val fixedClock = object : Clock {
            override fun now(): Instant = now
        }
        val repo = FakeCaptureRepository(clock = fixedClock)

        val fresh = capture(capturedAt = now.minus(1.hours))
        val stale = capture(capturedAt = now.minus(RawCapture.DEFAULT_RETENTION_DAYS.days).minus(1.hours))

        repo.record(fresh)
        repo.record(stale)

        repo.purgeExpired()

        val remaining = repo.observeLog().first()
        assertEquals(1, remaining.size)
        assertEquals(fresh.copy(id = remaining.first().id), remaining.first())
    }

    @Test
    fun `observeLog filters by result`() = runTest {
        val repo = FakeCaptureRepository()
        repo.record(capture(result = CaptureResult.PARSED))
        repo.record(capture(result = CaptureResult.UNRECOGNIZED))
        repo.record(capture(result = CaptureResult.PARSED))
        repo.record(capture(result = CaptureResult.IGNORED))

        val parsed = repo.observeLog(CaptureResult.PARSED).first()
        assertEquals(2, parsed.size)
        assertTrue(parsed.all { it.result == CaptureResult.PARSED })
        assertEquals(4, repo.observeLog().first().size)
        assertEquals(CaptureResult.IGNORED, repo.observeLog(CaptureResult.IGNORED).first().single().result)
    }

    @Test
    fun `clearLog removes everything`() = runTest {
        val repo = FakeCaptureRepository()
        repo.record(capture())
        repo.record(capture())

        repo.clearLog()

        assertEquals(0, repo.observeLog().first().size)
    }
}
