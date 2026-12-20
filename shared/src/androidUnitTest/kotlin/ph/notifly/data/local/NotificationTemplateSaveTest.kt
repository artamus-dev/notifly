package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.NotificationTemplateRepositoryImpl
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
class NotificationTemplateSaveTest {
    private fun template(pattern: String, type: TransactionType = TransactionType.EXPENSE, merchant: String? = null) =
        NotificationTemplate(sourceApp = "ph.test.bank", pattern = pattern, type = type, merchant = merchant)

    @Test fun savingNeverReplacesADifferentTemplateOfTheSameApp() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        try {
            val repository = NotificationTemplateRepositoryImpl(db.notificationTemplateDao())
            val firstId = repository.save(template("[TEST] Paid PHP {amount} to [TEST] STORE", merchant = "[TEST] Store"))
            val secondId = repository.save(template("[TEST] Received PHP {amount}", TransactionType.INCOME))
            // The same wording with another direction or merchant is a conflict, not an overwrite.
            assertFailsWith<IllegalArgumentException> { repository.save(template("[TEST]  paid php {amount} to [test] store", TransactionType.INCOME)) }
            // Editing one template onto another's wording must not delete the other.
            assertFailsWith<IllegalArgumentException> {
                repository.save(template("[TEST] Received PHP {amount}").copy(id = firstId))
            }
            val saved = repository.observe().first()
            assertEquals(setOf(firstId, secondId), saved.map { it.id }.toSet())
            assertEquals("[TEST] Store", saved.single { it.id == firstId }.merchant)
            // Editing a template in place still works.
            repository.save(saved.single { it.id == firstId }.copy(merchant = "[TEST] Renamed"))
            assertEquals("[TEST] Renamed", repository.observe().first().single { it.id == firstId }.merchant)
        } finally { db.close() }
    }
}
