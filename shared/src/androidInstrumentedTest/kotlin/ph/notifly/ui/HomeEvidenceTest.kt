package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Instant

/** No persisted ledger, wall-clock transactions, bills, dynamic palette or system chrome. */
@RunWith(AndroidJUnit4::class)
class HomeEvidenceTest {
    @get:Rule val compose = createComposeRule()
    private val fixedAt = Instant.parse("2026-01-01T00:00:00Z")
    private val transactions = DemoTransactions(listOf(Transaction(1, "[TEST] Grocery run", 245_050,
        type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = fixedAt,
        sourceApp = null, captureId = null, accountId = 2)))
    private val accounts = listOf(
        Account(1, "Everyday rewards credit card", AccountType.CARD, cardType = "Visa",
            balanceMinor = 1750000, creditLimitMinor = 5000000, balanceAsOf = fixedAt),
        Account(2, "[TEST] Everyday wallet", AccountType.WALLET,
            balanceMinor = 68723349, balanceAsOf = fixedAt))
    private val ledger = object : LedgerRepository by DemoLedger(transactions) {
        override fun observeAccounts() = flowOf(accounts)
        override fun observeDrafts() = flowOf(emptyList<CapturedDraft>())
    }
    private val store = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }
    private val model = HomeModel(transactions, DemoAllowList(), AppPreferences(store), ledger)
    private val review = TransactionsModel(transactions, ledger, initialFilters = TransactionFilters(needsReview = true))

    private fun capture(dark: Boolean, fontScale: Float) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { HomeScreen(model, demo = true, reviewModel = review) }
                }
            }
        }
        compose.waitUntil(10_000) { model.state.value.loaded && review.state.value.rows.isNotEmpty() }
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        compose.waitUntil(10_000) { model.state.value.accounts.size == accounts.size }
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
        val theme = if (dark) "dark" else "light"
        val name = "home-$theme-font$fontScale"
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        File(directory, "$name.json").writeText(JSONObject().apply {
            put("file", "$name.png")
            put("screen", "Home")
            put("theme", theme)
            put("fontScale", fontScale.toDouble())
            put("fixture", "home-v2")
            put("fixtureInstant", fixedAt.toString())
            put("width", image.width)
            put("height", image.height)
        }.toString(2))
    }

    @Test fun lightNormal() = capture(false, 1f)
    @Test fun lightLarge() = capture(false, 1.5f)
    @Test fun darkNormal() = capture(true, 1f)
    @Test fun darkLarge() = capture(true, 1.5f)
}
