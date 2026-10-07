package ph.notifly.data.share

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Where a draft's date came from, so the review reason can say so. */
enum class DateSource { RECEIPT, IMAGE_TIME, SHARE_TIME }

data class ReceiptDate(val at: Instant, val source: DateSource)

/**
 * Dates printed on receipts. [imageTime] is "the payment happened at or before this": it fills a
 * missing year, picks between day-first and month-first, and rejects a later reading as a misread.
 */
object ReceiptDates {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH = "(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?"
    private const val TIME = "(?:,?\\s+(?:at\\s+)?(\\d{1,2}):(\\d{2})(?::\\d{2})?\\s*([AaPp][Mm])?)?"
    private val monthFirst = Regex("(?i)(?<![\\p{L}\\p{N}])$MONTH\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?$TIME(?![\\p{L}\\p{N}])")
    private val dayFirst = Regex("(?i)(?<![\\p{L}\\p{N}])(\\d{1,2})\\s+$MONTH(?:,?\\s+(\\d{4}))?$TIME(?![\\p{L}\\p{N}])")
    private val numeric = Regex("(?<![\\p{N}/])(\\d{1,2})/(\\d{1,2})/(\\d{4})$TIME(?![\\p{N}/])")

    /** The first printed date that reads cleanly and is not after [imageTime]; null when none does. */
    fun fromText(text: String, imageTime: Instant?, zone: TimeZone): Instant? {
        val bound = imageTime?.toLocalDateTime(zone)
        val found = mutableListOf<Pair<Int, List<LocalDateTime>>>()
        monthFirst.findAll(text).forEach { m ->
            val g = m.groupValues
            found += m.range.first to listOfNotNull(build(g[3].toIntOrNull(), month(g[1]), g[2].toInt(), g[4], g[5], g[6], bound))
        }
        dayFirst.findAll(text).forEach { m ->
            val g = m.groupValues
            found += m.range.first to listOfNotNull(build(g[3].toIntOrNull(), month(g[2]), g[1].toInt(), g[4], g[5], g[6], bound))
        }
        numeric.findAll(text).forEach { m ->
            val g = m.groupValues
            val year = g[3].toInt()
            // Month-first is the local convention; day-first only when it is the one reading that fits.
            found += m.range.first to listOfNotNull(
                build(year, g[1].toInt(), g[2].toInt(), g[4], g[5], g[6], bound),
                build(year, g[2].toInt(), g[1].toInt(), g[4], g[5], g[6], bound).takeIf { g[1] != g[2] },
            )
        }
        for ((_, readings) in found.sortedBy { it.first }) {
            val fits = readings.filter { bound == null || it <= bound }
            if (fits.isNotEmpty()) return fits.first().toInstant(zone)
        }
        return null
    }

    private fun month(name: String) = months.indexOf(name.take(3).lowercase()) + 1

    private fun build(year: Int?, month: Int, day: Int, hour: String, minute: String, meridiem: String, bound: LocalDateTime?): LocalDateTime? {
        val y = year ?: bound?.year ?: return null
        val date = runCatching { LocalDate(y, month, day) }.getOrNull() ?: return null
        // A year-less date later than the bound belongs to the year before.
        val adjusted = if (year == null && bound != null && date > bound.date) runCatching { LocalDate(y - 1, month, day) }.getOrNull() ?: return null else date
        if (hour.isEmpty()) {
            val noon = adjusted.atTime(12, 0)
            return if (bound != null && adjusted == bound.date && noon > bound) bound else noon
        }
        var h = hour.toInt()
        val m = minute.toInt()
        if (meridiem.isNotEmpty()) {
            if (h !in 1..12) return null
            h = h % 12 + if (meridiem.lowercase() == "pm") 12 else 0
        }
        if (h > 23 || m > 59) return null
        return adjusted.atTime(h, m)
    }
}
