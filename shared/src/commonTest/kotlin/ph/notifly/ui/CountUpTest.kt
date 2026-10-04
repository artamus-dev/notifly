package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class CountUpTest {
    @Test fun rollKeepsLengthAndSeparatorsAndFloorsDigits() {
        val text = money(-123_456_78)
        assertEquals(text, rollDigits(text, 1f))
        val start = rollDigits(text, 0f)
        assertEquals(text.length, start.length)
        assertEquals(text.map { if (it in '0'..'9') '0' else it }.joinToString(""), start)
        assertEquals(text.length, rollDigits(text, 0.55f).length)
        assertEquals("4", rollDigits("9", 0.55f))
    }
}
