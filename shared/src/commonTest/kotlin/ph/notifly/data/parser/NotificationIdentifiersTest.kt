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

    @Test fun secretMentionsCoverCommonWordingWithoutMatchingOrdinaryAlerts() {
        for (text in listOf("Your OTP is 123456", "OTPs expire in 5 minutes", "Enter your MPIN", "New PIN set",
            "one-time password: 123456", "One\u2011time passwords", "One time code 123456", "Passcode 123456",
            "Verification code: 123456", "Security codes", "Log-in code 123456", "CVV 123",
            "123456 is your GCash code", "Use this code to sign in", "Paid PHP 100.00. Never share your OTP.")) {
            assertTrue(NotificationIdentifiers.mentionsSecret(text), text)
        }
        for (text in listOf("", "You paid PHP 100.00 to SHOP. Ref: ABC789", "Shopping with spinning rewards",
            "Approval code 123456 for PHP 50.00", "Opinion poll", "Order number: 000123 has shipped.")) {
            assertFalse(NotificationIdentifiers.mentionsSecret(text), text)
        }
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
