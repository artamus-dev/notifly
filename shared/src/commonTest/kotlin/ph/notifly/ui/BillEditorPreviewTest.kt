package ph.notifly.ui

import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.BillRepeat
import ph.notifly.domain.model.TransactionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class BillEditorPreviewTest {
    private val jan31 = Bill(id = 1, name = "[TEST] Rent", amountMinor = 100, startsOn = LocalDate.parse("2026-01-31"),
        repeat = BillRepeat.MONTHLY, settled = 1, status = TransactionStatus.CONFIRMED, createdAt = Instant.fromEpochMilliseconds(0))

    private fun BillEditorState.ends() = previewDates()!!.map { it.second.toString() }

    @Test fun anUntouchedScheduleKeepsItsMonthEndAnchor() {
        val state = BillEditorState(original = jan31, due = LocalDate.parse("2026-02-28"), repeat = BillRepeat.MONTHLY)
        assertEquals(listOf("2026-02-28", "2026-03-31", "2026-04-30"), state.ends())
    }

    @Test fun aMovedScheduleStartsAFreshSeries() {
        val state = BillEditorState(original = jan31, due = LocalDate.parse("2026-03-05"), repeat = BillRepeat.MONTHLY)
        assertEquals(listOf("2026-03-05", "2026-04-05", "2026-05-05"), state.ends())
    }

    @Test fun aWindowChangeStillPreviewsTheOriginalSeriesAsRanges() {
        val state = BillEditorState(original = jan31, due = LocalDate.parse("2026-02-28"), repeat = BillRepeat.MONTHLY, windowDays = "9")
        assertEquals(LocalDate.parse("2026-03-22") to LocalDate.parse("2026-03-31"), state.previewDates()!![1])
    }
}
