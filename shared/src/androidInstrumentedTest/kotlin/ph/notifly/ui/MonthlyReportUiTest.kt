package ph.notifly.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Clock
import kotlinx.datetime.toLocalDateTime

@RunWith(AndroidJUnit4::class)
class MonthlyReportUiTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()

    private val zone = TimeZone.currentSystemDefault()

    private fun row(id: Long, month: LocalDate, day: Int, amount: Long, type: TransactionType, title: String, category: String) =
        Transaction(id, title, amount, type = type, status = TransactionStatus.CONFIRMED, category = category,
            occurredAt = LocalDate(month.year, month.month, day).atTime(LocalTime(12, 0)).toInstant(zone),
            sourceApp = null, captureId = null, accountId = 1, note = "[TEST] private note")

    private fun screenshot(context: Context, name: String) {
        compose.waitForIdle()
        val bitmap = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun scrollToSave() = compose.onNode(hasScrollAction()).performScrollToNode(hasText("Save PDF…"))

    @Test fun previewShowsExactTotalsAndSavingNeedsConfirmation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "monthly-report-test.pdf").also { it.delete() }
        val launched = mutableListOf<Intent>()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                launched.add(contract.createIntent(context, input))
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val today = Clock.System.now().toLocalDateTime(zone).date
        val month = lastCompletedMonth(today)
        val source = DemoTransactions(listOf(
            row(1, month, 3, 1_234_567, TransactionType.INCOME, "[TEST] Pay", "Salary"),
            row(2, month, 5, 250_001, TransactionType.EXPENSE, "[TEST] Groceries", "Food"),
        ))
        val ledger = DemoLedger(source)
        val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flowOf(androidx.datastore.preferences.core.emptyPreferences())
            override suspend fun updateData(transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(androidx.datastore.preferences.core.emptyPreferences())
        }
        val preferences = AppPreferences(store)
        compose.setContent {
            org.koin.compose.KoinApplication(application = { modules(org.koin.dsl.module { single { preferences } }) }) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    NotiflyTheme(themeMode = ThemeMode.LIGHT) {
                        MonthlyReportScreen(viewModel { MonthlyReportModel(source, ledger, preferences) }, demo = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Preview").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(reportMonthLabel(month)).assertExists()
        compose.onNodeWithText(money(1_234_567)).assertExists()
        compose.onNodeWithText(money(250_001)).assertExists()
        compose.onNodeWithText(money(1_234_567 - 250_001)).assertExists()
        screenshot(context, "monthly-report-preview.png")

        scrollToSave()
        compose.onNodeWithText("Save PDF…").performClick()
        compose.onNodeWithText("Save a readable PDF?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue("Cancelling must not open the file picker", launched.isEmpty())

        scrollToSave()
        compose.onNodeWithText("Save PDF…").performClick()
        compose.onNodeWithText("Choose location").performClick()
        compose.waitUntil(10_000) { file.length() > 0 }
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.single().action)
        assertEquals("application/pdf", launched.single().type)
        assertTrue(file.readBytes().copyOf(5).decodeToString() == "%PDF-")
        assertTrue("Notes must never reach the file", !file.readBytes().decodeToString(throwOnInvalidSequence = false).contains("private note"))
        file.delete()
    }

    @Test fun anEmptyMonthCannotBeSaved() {
        val source = DemoTransactions(emptyList())
        val ledger = DemoLedger(source)
        val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flowOf(androidx.datastore.preferences.core.emptyPreferences())
            override suspend fun updateData(transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(androidx.datastore.preferences.core.emptyPreferences())
        }
        val preferences = AppPreferences(store)
        compose.setContent {
            org.koin.compose.KoinApplication(application = { modules(org.koin.dsl.module { single { preferences } }) }) {
                NotiflyTheme(themeMode = ThemeMode.LIGHT) { MonthlyReportScreen(viewModel { MonthlyReportModel(source, ledger, preferences) }, demo = false) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Preview").fetchSemanticsNodes().isNotEmpty() }
        scrollToSave()
        compose.onNodeWithText("Save PDF…").assertIsNotEnabled()
    }

    @Test fun writerProducesOnePdfPagePerLayoutPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val accounts = listOf(Account(1, "[TEST] Wallet", AccountType.WALLET), Account(2, "[TEST] Bank with a rather long name", AccountType.BANK))
        val month = LocalDate(2026, 11, 1)
        val categories = listOf("Food", "Transport", "Shopping & gifts", "Bills")
        val rows = listOf(row(1, month, 2, 4_800_000, TransactionType.INCOME, "[TEST] Pay", "Salary")) +
            (2L..220L).map { i -> row(i, month, 1 + (i % 28).toInt(), i * 137 + 1, TransactionType.EXPENSE,
                "[TEST] A very long merchant name that has to be cut with an ellipsis $i", categories[(i % 4).toInt()]) } +
            row(300, month, 9, 500_000, TransactionType.TRANSFER, "[TEST] To bank", "Transfer").copy(toAccountId = 2, feeMinor = 1_500)
        val report = monthlyReport(rows, rows, accounts, emptySet(), month, LocalDate(2026, 12, 21), zone)
        val pages = layoutReport(report, ReportSections(), LocalDate(2026, 12, 21))
        val file = File(context.cacheDir, "monthly-report-writer.pdf")
        file.outputStream().use { writeReportPdf(pages, it) }
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                assertEquals(pages.size, renderer.pageCount)
                // Evidence for review: first and last page as images, synthetic data only.
                listOf(0, renderer.pageCount - 1).forEach { index ->
                    renderer.openPage(index).use { page ->
                        val bitmap = android.graphics.Bitmap.createBitmap(page.width * 2, page.height * 2, android.graphics.Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        File(context.getExternalFilesDir(null), "monthly-report-page-${index + 1}.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
            }
        }
        assertTrue(pages.size > 1)
        file.delete()
    }
}
