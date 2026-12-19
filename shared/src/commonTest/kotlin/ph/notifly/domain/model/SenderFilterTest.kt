package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SenderFilterTest {
    @Test fun matchesWholeSenderLabelsIgnoringCaseAndOuterWhitespace() {
        assertTrue(notificationHasBlockedSender(listOf("Friend", "  BANK  "), listOf("bank")))
        assertFalse(notificationHasBlockedSender(listOf("Banking"), listOf("Bank")))
        assertFalse(notificationHasBlockedSender(emptyList(), listOf("Bank")))
        assertFalse(notificationHasBlockedSender(listOf("Bank"), emptyList()))
    }
}
