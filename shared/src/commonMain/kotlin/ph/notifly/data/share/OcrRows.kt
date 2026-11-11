package ph.notifly.data.share

import ph.notifly.domain.source.OcrLine

/**
 * Rebuilds visual rows from recognized lines. A label and its value sit in different
 * columns, but the parser links them only within a couple of lines, so each row becomes one line of text.
 */
object OcrRows {
    fun toText(lines: List<OcrLine>): String {
        val rows = mutableListOf<MutableList<OcrLine>>()
        val bounds = mutableListOf<IntArray>()
        for (line in lines.filter { it.text.isNotBlank() && it.bottom > it.top }.sortedBy { it.top }) {
            val at = bounds.indexOfFirst { overlapsEnough(it[0], it[1], line) }
            if (at < 0) {
                rows += mutableListOf(line)
                bounds += intArrayOf(line.top, line.bottom)
            } else {
                rows[at] += line
                bounds[at][0] = minOf(bounds[at][0], line.top)
                bounds[at][1] = maxOf(bounds[at][1], line.bottom)
            }
        }
        return rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString(" ") { it.text.trim() } }
    }

    private fun overlapsEnough(top: Int, bottom: Int, line: OcrLine): Boolean {
        val overlap = minOf(bottom, line.bottom) - maxOf(top, line.top)
        return overlap * 2 >= minOf(bottom - top, line.bottom - line.top)
    }
}
