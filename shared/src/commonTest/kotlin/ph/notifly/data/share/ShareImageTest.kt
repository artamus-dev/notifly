package ph.notifly.data.share

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import ph.notifly.domain.source.OcrLine
import ph.notifly.domain.source.SharedImageMeta

class ShareImageTest {
    private val utc = TimeZone.UTC
    private fun line(text: String, left: Int, top: Int, right: Int = left + 100, bottom: Int = top + 20) =
        OcrLine(text, left, top, right, bottom, 0.9f)
    private fun at(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0) = LocalDateTime(y, mo, d, h, mi).toInstant(utc)

    // OcrRows

    @Test fun twoColumnsJoinIntoOneRow() {
        val text = OcrRows.toText(listOf(line("PHP 100.00", 300, 100), line("Amount", 10, 102), line("Ref No. ABC123", 10, 140)))
        assertEquals("Amount PHP 100.00\nRef No. ABC123", text)
    }

    @Test fun slightSkewStillJoins() {
        assertEquals("Total 5", OcrRows.toText(listOf(line("5", 300, 108), line("Total", 10, 100))))
    }

    @Test fun wrappedLabelStaysTwoRows() {
        assertEquals("Sent to\nJuan", OcrRows.toText(listOf(line("Sent to", 10, 100), line("Juan", 10, 125))))
    }

    @Test fun bannerStaysApart() {
        assertEquals("Receipt\nAmount 1", OcrRows.toText(listOf(line("Receipt", 10, 10, bottom = 60), line("Amount", 10, 100), line("1", 200, 100))))
    }

    // ShareSourceRules

    private val installed = mapOf("bpi" to "com.bpi", "gcash" to "com.gcash", "maya" to "com.maya")
    private fun decide(meta: SharedImageMeta, text: String = "") = ShareSourceRules.decide(meta, text, installed, "ph.notifly")

    @Test fun providerOwnerWins() = assertEquals("com.gcash", decide(SharedImageMeta(providerPackage = "com.gcash")))
    @Test fun relayProviderSaysNothing() = assertNull(decide(SharedImageMeta(providerPackage = "com.google.android.apps.photos")))
    @Test fun ownProviderIsNeverASource() = assertNull(decide(SharedImageMeta(providerPackage = "ph.notifly")))
    @Test fun bpiFilename() = assertEquals("com.bpi", decide(SharedImageMeta(displayName = "BPI_Saved_10052026.png")))
    @Test fun mayaFilename() = assertEquals("com.maya", decide(SharedImageMeta(displayName = "paymaya_1790000000000.jpg")))
    @Test fun samsungScreenshotMatchesInstalledLabel() =
        assertEquals("com.gcash", decide(SharedImageMeta(displayName = "Screenshot_20261005_154700_GCash.jpg")))
    @Test fun reactNativeAndShareJpegSayNothing() {
        assertNull(decide(SharedImageMeta(displayName = "ReactNative-snapshot-image123.png")))
        assertNull(decide(SharedImageMeta(displayName = "share.jpeg")))
    }
    @Test fun oneBankNamedInTextCounts() = assertEquals("com.bpi", decide(SharedImageMeta(), "Transfer successful BPI"))
    @Test fun twoBanksInTextSayNothing() = assertNull(decide(SharedImageMeta(), "GCash to BPI"))
    @Test fun filenameContradictedByTextIsUnknown() =
        assertNull(decide(SharedImageMeta(displayName = "paymaya_1790000000000.jpg"), "Sent to BPI account"))
    @Test fun agreeingSignalsHold() =
        assertEquals("com.maya", decide(SharedImageMeta(providerPackage = "com.maya", displayName = "paymaya_1790000000000.jpg"), "Maya"))

    @Test fun referrerAloneNamesNothing() = assertNull(decide(SharedImageMeta(referrerPackage = "com.gcash")))
    @Test fun agreeingReferrerKeepsSource() =
        assertEquals("com.gcash", decide(SharedImageMeta(providerPackage = "com.gcash", referrerPackage = "com.gcash")))
    @Test fun disagreeingReferrerVetoes() =
        assertNull(decide(SharedImageMeta(providerPackage = "com.gcash", referrerPackage = "com.maya")))
    @Test fun relayOrUnknownReferrerIsSilence() {
        assertEquals("com.gcash", decide(SharedImageMeta(providerPackage = "com.gcash", referrerPackage = "com.google.android.apps.photos")))
        assertEquals("com.gcash", decide(SharedImageMeta(providerPackage = "com.gcash", referrerPackage = "com.unknown.sender")))
    }

    @Test fun filenameTimes() {
        assertEquals(at(2026, 10, 5, 15, 47), ShareSourceRules.fileNameTime("Screenshot_20261005_154700_GCash.jpg", utc))
        assertEquals(1_790_000_000_000, ShareSourceRules.fileNameTime("paymaya_1790000000000.jpg", utc)?.toEpochMilliseconds())
        assertNull(ShareSourceRules.fileNameTime("share.jpeg", utc))
    }

    // ReceiptDates

    @Test fun monthNameWithTime() = assertEquals(at(2026, 10, 5, 15, 47), ReceiptDates.fromText("Oct 5, 2026 3:47 PM", null, utc))
    @Test fun dayMonthName() = assertEquals(at(2026, 10, 5, 12), ReceiptDates.fromText("05 Oct 2026", null, utc))
    @Test fun numericIsMonthFirst() = assertEquals(at(2026, 10, 5, 12), ReceiptDates.fromText("10/05/2026", null, utc))
    @Test fun numericFallsToDayFirstWhenMonthFirstIsAfterTheImage() =
        assertEquals(at(2026, 5, 10, 12), ReceiptDates.fromText("10/05/2026", at(2026, 6, 1), utc))
    @Test fun dateAfterImageTimeIsRejected() = assertNull(ReceiptDates.fromText("Oct 5, 2026", at(2026, 9, 1), utc))
    @Test fun missingYearComesFromImageTime() = assertEquals(at(2026, 10, 5, 12), ReceiptDates.fromText("Oct 5", at(2026, 10, 20), utc))
    @Test fun missingYearAfterImageDateBelongsToPriorYear() = assertEquals(at(2025, 12, 30, 12), ReceiptDates.fromText("Dec 30", at(2026, 1, 2), utc))
    @Test fun noDateIsNull() = assertNull(ReceiptDates.fromText("Amount 100.00 Ref 123456", at(2026, 1, 1), utc))
}
