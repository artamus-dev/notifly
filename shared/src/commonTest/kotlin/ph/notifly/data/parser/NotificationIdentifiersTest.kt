package ph.notifly.data.parser

import ph.notifly.domain.model.IdentifierType.*
import ph.notifly.domain.model.NotificationIdentifier
import kotlin.test.*

class NotificationIdentifiersTest {
    @Test fun preservesTypedValuesInOrderAndDeduplicatesOnlyExactMatches() {
        assertEquals(listOf(
            NotificationIdentifier(ORDER, "00123"),
            NotificationIdentifier(TRANSACTION, "TX-987"),
            NotificationIdentifier(REFERENCE, "AbC_01.2/3"),
            NotificationIdentifier(REFERENCE, "00123"),
        ), NotificationIdentifiers.extract(
            "Order #00123 paid. Transaction ID: TX-987. Ref. No. AbC_01.2/3. Order #00123; Reference: 00123.",
        ))
        assertEquals(listOf(NotificationIdentifier(ORDER, "000001")),
            NotificationIdentifiers.extract("Order number: 000001 has shipped."))
        assertEquals(listOf(NotificationIdentifier(REFERENCE, "627409593051")),
            NotificationIdentifiers.extract("Card ending 8034. Ref. No. 627409593051"))
    }

    @Test fun secretsAnywhereRejectAllIdentifiersAndWordLookalikesDoNot() {
        for (cue in listOf("OTP", "otp", "PIN", "pin", "one time pin", "one-time PIN", "one time password",
            "one time passcode", "one-time passcode", "verification code")) {
            for (text in listOf("$cue: 123456. Ref: ABC789", "Ref: ABC789. $cue: 123456"))
                assertNull(NotificationIdentifiers.extract(text), text)
        }
        assertEquals(listOf(NotificationIdentifier(ORDER, "00123")),
            NotificationIdentifiers.extract("Shopping with spinning rewards. Order #00123."))
        for (lookalike in listOf("one time passwords", "one time passcodeword", "one-time passcodes"))
            assertEquals(listOf(NotificationIdentifier(REFERENCE, "ABC789")),
                NotificationIdentifiers.extract("Ref: ABC789. $lookalike"), lookalike)
    }

    @Test fun excludesUnlabeledOtherIdentifiersMasksMissingAndMalformedValues() {
        for (text in listOf("", "123456", "Order confirmed", "Order has shipped", "Ref: ****1234",
            "Reference: xxxx1234", "Transaction ID: pending", "Reference:", "Order ID: AB@123", "Ref: N/A",
            "Account number: 123456. Card: 9876. Tracking number: TR123. Invoice number: IN456.",
            "Reference: " + "1".repeat(129), "x".repeat(8193) + " Ref: ABC123")) {
            assertNull(NotificationIdentifiers.extract(text), text.take(100))
        }
    }

    @Test fun rejectsPartialValuesOverlappingLabelsAndAmbiguousBareProse() {
        for (text in listOf(
            "Reference: 123:456",
            "Order ID: AB,123",
            "Transaction PHP500 completed",
            "Order 5 items",
        )) {
            assertNull(NotificationIdentifiers.extract(text), text)
        }
        assertEquals(listOf(NotificationIdentifier(REFERENCE, "ABC123")),
            NotificationIdentifiers.extract("Order ID: Reference: ABC123"))
    }
}
