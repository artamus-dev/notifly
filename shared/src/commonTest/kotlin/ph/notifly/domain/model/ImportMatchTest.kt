package ph.notifly.domain.model

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class ImportMatchTest {
    private val utc = TimeZone.UTC
    private fun tx(title: String = "Coffee Shop", amount: Long = 12_500, at: String = "2026-03-10T12:00:00Z", account: Long = 1,
        refs: List<String> = emptyList(), currency: String = "PHP") = Transaction(title = title, amountMinor = amount, currency = currency,
        type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Food", occurredAt = Instant.parse(at),
        sourceApp = null, captureId = null, accountId = account,
        identifiers = refs.map { NotificationIdentifier(IdentifierType.REFERENCE, it) }.ifEmpty { null })

    @Test fun amountAloneNeverMatches() {
        val m = classifyImport(tx(at = "2026-03-20T00:00:00Z", title = "Other"), listOf(tx()), utc)
        assertEquals(ImportMatchKind.NEW, m.kind); assertNull(m.existing)
    }

    @Test fun sameReferenceMatchesEvenWhenDateDiffers() {
        val m = classifyImport(tx(refs = listOf("R1"), at = "2026-04-01T00:00:00Z"), listOf(tx(refs = listOf("R1"))), utc)
        assertEquals(ImportMatchKind.MATCHED, m.kind); assertEquals(ImportEvidence.REFERENCE, m.evidence.first())
    }

    @Test fun referenceWithDifferentAmountIsNew() {
        assertEquals(ImportMatchKind.NEW, classifyImport(tx(refs = listOf("R1"), amount = 1), listOf(tx(refs = listOf("R1"))), utc).kind)
    }

    @Test fun dateAndMerchantMatchByCalendarDay() {
        val m = classifyImport(tx(title = "COFFEE SHOP #4", at = "2026-03-11T00:00:00Z"), listOf(tx(at = "2026-03-10T23:59:00Z")), utc)
        assertEquals(ImportMatchKind.MATCHED, m.kind)
    }

    @Test fun dateWithoutMerchantIsPossibleDuplicate() {
        assertEquals(ImportMatchKind.POSSIBLE_DUPLICATE, classifyImport(tx(title = "Gym"), listOf(tx()), utc).kind)
    }

    @Test fun twoDaysApartOrOtherAccountOrCurrencyIsNew() {
        assertEquals(ImportMatchKind.NEW, classifyImport(tx(at = "2026-03-12T12:00:00Z"), listOf(tx()), utc).kind)
        assertEquals(ImportMatchKind.NEW, classifyImport(tx(account = 2), listOf(tx()), utc).kind)
        assertEquals(ImportMatchKind.NEW, classifyImport(tx(currency = "USD"), listOf(tx()), utc).kind)
    }

    @Test fun tinyMerchantNamesNeverMatch() {
        assertEquals(ImportMatchKind.POSSIBLE_DUPLICATE, classifyImport(tx(title = "A"), listOf(tx(title = "Aa")), utc).kind)
    }
}
