package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith

class BudgetGroupTest {
    @Test fun percentageLimitUsesBasisPointsAndRoundsDownToMinorUnits() {
        val group = BudgetGroup(name = "Shared", incomeBasisPoints = 3_333)
        assertEquals(4_114L, group.limit(12_345))
        assertNull(group.limit(null))
        assertFailsWith<IllegalArgumentException> { BudgetGroup(name = "Bad", incomeBasisPoints = 0).validate() }
    }
}
