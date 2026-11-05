package ph.notifly.data.local

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ph.notifly.data.repository.AllowListRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InstalledAppsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = shadowOf(context.packageManager)
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val installed = InstalledApps(context, db)
    private val repository = AllowListRepositoryImpl(db.allowedAppDao(), installed.packages)
    private val bank = "ph.test.bank"
    private val other = "ph.test.other"

    private fun install(pkg: String, flags: Int = 0) {
        manager.installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = "[TEST] $pkg"
                this.flags = flags
            }
        })
    }

    @After fun close() = db.close()

    @Test fun uninstallRemovesChoiceAndRevokesOnlyMissingConsentWhileKeepingFinancialHistory() = runTest {
        install(bank); install(other)
        installed.refresh()
        val original = AllowedAppEntity(bank, "[TEST] Bank", "Bank", true, capturedCount = 7, finance = true)
        db.allowedAppDao().upsert(original)
        repository.setListening(other, true)
        val account = Account(name = "[TEST] Savings", type = AccountType.BANK, linkedApps = setOf(bank), primaryApps = setOf(bank))
        val accountId = db.ledgerDao().saveAccount(account)
        val savedAccount = db.ledgerDao().observeAccounts().first().single()
        val links = db.ledgerDao().links()
        val transaction = Transaction(title = "[TEST] Historical", amountMinor = 12345L,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Misc",
            occurredAt = Instant.fromEpochMilliseconds(1_700_000_000_000L), sourceApp = bank, captureId = null, accountId = accountId)
        val id = db.transactionDao().upsert(transaction.toEntity())
        val savedTransaction = db.transactionDao().byId(id)

        manager.removePackage(bank)
        installed.refresh()

        assertFalse(repository.observeInstalled().first().any { it.packageName == bank })
        assertTrue(repository.isAllowed(other))
        assertFalse(repository.isAllowed(bank))
        assertEquals(original.copy(listening = false), db.allowedAppDao().observeAll().first().single { it.packageName == bank })
        assertEquals(savedAccount, db.ledgerDao().observeAccounts().first().single())
        assertEquals(links, db.ledgerDao().links())
        assertEquals(savedTransaction, db.transactionDao().byId(id))

        install(bank)
        installed.refresh()
        assertTrue(repository.observeInstalled().first().any { it.packageName == bank })
        assertFalse(repository.isAllowed(bank))
        assertEquals(7, repository.observeAll().first().single { it.packageName == bank }.capturedCount)
    }

    @Test fun savedChoicesStayVisibleUntilTheFirstSnapshot() = runTest {
        db.allowedAppDao().upsert(AllowedAppEntity(bank, "[TEST] Bank", "Bank", true, finance = true))
        assertEquals(listOf(bank), repository.observeInstalled().first().map { it.packageName })
        installed.refresh()
        assertTrue(repository.observeInstalled().first().isEmpty())
    }

    @Test fun replacementAndRepeatedRefreshPreserveConsentAndDoNotCreateDuplicateRows() = runTest {
        install(bank)
        installed.refresh()
        repository.setListening(bank, true)
        repository.setFinance(bank, true)
        install(bank)
        installed.refresh(); installed.refresh()
        assertTrue(repository.isAllowed(bank))
        assertTrue(repository.observeInstalled().first().single { it.packageName == bank }.finance)
        assertEquals(1, repository.observeAll().first().count { it.packageName == bank })
    }

    @Test fun emptySnapshotRevokesConsentWithoutDeletingRowsOrCategories() = runTest {
        db.allowedAppDao().upsert(AllowedAppEntity(bank, "[TEST] Bank", "Bank", true, categoryId = 42))
        db.allowedAppDao().reconcileInstalled(emptyList(), emptySet())
        val saved = db.allowedAppDao().observeAll().first().single()
        assertFalse(saved.listening)
        assertEquals(42L, saved.categoryId)
    }

    @Test fun nonLaunchableSystemAppsAreNotChoicesButDoNotLoseSavedConsent() = runTest {
        install(bank, ApplicationInfo.FLAG_SYSTEM)
        db.allowedAppDao().upsert(AllowedAppEntity(bank, "[TEST] System", "System", true))
        installed.refresh()
        assertFalse(repository.observeInstalled().first().any { it.packageName == bank || it.packageName == context.packageName })
        assertTrue(repository.isAllowed(bank))
    }

    @Test @Config(sdk = [35])
    fun restrictedVisibilityKeepsLastSnapshotAndConsent() = runTest {
        shadowOf(context as android.app.Application).grantPermissions(Manifest.permission.QUERY_ALL_PACKAGES)
        install(bank)
        installed.refresh()
        repository.setListening(bank, true)
        val previous = installed.packages.value
        shadowOf(context as android.app.Application).denyPermissions(Manifest.permission.QUERY_ALL_PACKAGES)
        manager.removePackage(bank)
        assertFailsWith<IllegalStateException> { installed.refresh() }
        assertEquals(previous, installed.packages.value)
        assertTrue(repository.isAllowed(bank))
    }
}
