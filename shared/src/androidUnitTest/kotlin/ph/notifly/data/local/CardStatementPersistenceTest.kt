package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.domain.model.*
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class CardStatementPersistenceTest {
    private val today = LocalDate(2030, 12, 1)

    private fun statement(card: Long, closingOn: LocalDate = LocalDate(2030, 11, 5)) = CardStatement(cardAccountId = card,
        closingOn = closingOn, closingBalanceMinor = 500_000, minimumDueMinor = 50_000, dueOn = LocalDate(2030, 11, 25))

    private suspend fun withDb(block: suspend (AppDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            block(db)
        } finally { db.close() }
    }

    private suspend fun AppDatabase.card(name: String) = ledgerDao().saveAccount(Account(name = name, type = AccountType.CARD))

    @Test fun saveStoresAndUpdateKeepsTheId() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            val id = dao.save(statement(card), today)
            assertEquals(listOf(statement(card).copy(id = id)), dao.observe().first().map { it.toDomain() })
            assertEquals(id, dao.save(statement(card).copy(id = id, closingBalanceMinor = 400_000), today))
            val stored = dao.observe().first().single().toDomain()
            assertEquals(id, stored.id)
            assertEquals(400_000L, stored.closingBalanceMinor)
        }
    }

    @Test fun invalidStatementsAreRejected() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            assertFailsWith<IllegalArgumentException> { dao.save(statement(card, closingOn = LocalDate(2030, 12, 2)), today) }
            assertFailsWith<IllegalArgumentException> { dao.save(statement(card).copy(minimumDueMinor = 500_001), today) }
            assertFailsWith<IllegalArgumentException> { dao.save(statement(card).copy(dueOn = LocalDate(2030, 11, 5)), today) }
            assertTrue(dao.observe().first().isEmpty())
        }
    }

    @Test fun onlyAnExistingCardTakesStatements() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val wallet = db.ledgerDao().saveAccount(Account(name = "[TEST] Wallet", type = AccountType.WALLET))
            assertEquals("Choose a card.", assertFailsWith<IllegalArgumentException> { dao.save(statement(wallet), today) }.message)
            assertEquals("Choose a card.", assertFailsWith<IllegalArgumentException> { dao.save(statement(9_999), today) }.message)
        }
    }

    @Test fun aCardHasOneStatementPerClosingDate() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            val other = db.card("[TEST] Other card")
            dao.save(statement(card), today)
            assertEquals("This card already has a statement for that closing date.",
                assertFailsWith<IllegalArgumentException> { dao.save(statement(card), today) }.message)
            dao.save(statement(other), today)
            assertEquals(2, dao.observe().first().size)
        }
    }

    @Test fun deletingACardRemovesOnlyItsStatements() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            val other = db.card("[TEST] Other card")
            dao.save(statement(card), today)
            dao.save(statement(other), today)
            db.ledgerDao().deleteAccount(card)
            assertEquals(listOf(other), dao.observe().first().map { it.cardAccountId })
        }
    }

    @Test fun aCardWithStatementsCannotChangeType() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val ledger = db.ledgerDao()
            val card = db.card("[TEST] Card")
            val id = dao.save(statement(card), today)
            assertFailsWith<IllegalArgumentException> { ledger.saveAccount(Account(card, "[TEST] Card", AccountType.WALLET)) }
            assertEquals(1, dao.observe().first().size)
            dao.delete(id)
            ledger.saveAccount(Account(card, "[TEST] Card", AccountType.WALLET))
        }
    }

    private fun draft(card: Long, dueOn: LocalDate? = LocalDate(2030, 11, 25), balance: Long? = 500_000, minimum: Long? = null,
                      noticedOn: LocalDate = LocalDate(2030, 11, 6)) = StatementDraft(cardAccountId = card, closingOn = null,
        closingBalanceMinor = balance, minimumDueMinor = minimum, dueOn = dueOn, noticedOn = noticedOn, sourceApp = "[TEST] bank")

    private suspend fun CardStatementDao.drafts() = observeDrafts().first().map { it.toDomain() }

    @Test fun aDraftIsNoStatementUntilConfirmedAndARejectedOneStays() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card))
            assertTrue(dao.observe().first().isEmpty())
            val waiting = dao.drafts().single()
            assertNull(waiting.minimumDueMinor)

            assertFailsWith<IllegalArgumentException> { dao.confirmDraft(waiting.id, statement(card).copy(minimumDueMinor = 500_001), today) }
            assertFailsWith<IllegalArgumentException> { dao.confirmDraft(waiting.id, statement(db.card("[TEST] Other card")), today) }
            assertEquals(listOf(waiting), dao.drafts())
            assertTrue(dao.observe().first().isEmpty())

            dao.confirmDraft(waiting.id, statement(card), today)
            assertTrue(dao.drafts().isEmpty())
            assertEquals(500_000L, dao.observe().first().single().closingBalanceMinor)
            assertFailsWith<IllegalArgumentException> { dao.confirmDraft(waiting.id, statement(card), today) }
        }
    }

    @Test fun repeatNoticesFillBlanksButNeverAddOrOverwrite() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card))
            dao.recordDraft(draft(card, balance = 400_000, minimum = 25_000, noticedOn = LocalDate(2030, 11, 20)))
            val merged = dao.drafts().single()
            assertEquals(500_000L, merged.closingBalanceMinor)
            assertEquals(25_000L, merged.minimumDueMinor)
            assertEquals(LocalDate(2030, 11, 6), merged.noticedOn)

            // Another due date is another statement, and so is another card.
            dao.recordDraft(draft(card, dueOn = LocalDate(2030, 12, 25)))
            dao.recordDraft(draft(db.card("[TEST] Other card")))
            assertEquals(3, dao.drafts().size)
        }
    }

    @Test fun undatedNoticesRepeatOnlyWithinOneCycle() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card, dueOn = null))
            dao.recordDraft(draft(card, dueOn = null, noticedOn = LocalDate(2030, 11, 8)))
            assertEquals(1, dao.drafts().size)
            dao.recordDraft(draft(card, dueOn = null, noticedOn = LocalDate(2030, 12, 6)))
            dao.recordDraft(draft(card, dueOn = null, balance = 1))
            assertEquals(3, dao.drafts().size)
        }
    }

    @Test fun aNoticeForASavedStatementAddsNoDraft() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.save(statement(card), today)
            dao.recordDraft(draft(card))
            dao.recordDraft(draft(card, dueOn = null).copy(closingOn = LocalDate(2030, 11, 5)))
            // A reminder without dates is the saved statement again when its figures agree within the cycle.
            dao.recordDraft(draft(card, dueOn = null))
            assertTrue(dao.drafts().isEmpty())
            dao.recordDraft(draft(card, dueOn = null, balance = 1))
            dao.recordDraft(draft(card, dueOn = null, noticedOn = LocalDate(2030, 12, 6)))
            assertEquals(2, dao.drafts().size)
        }
    }

    @Test fun anUndatedReminderJoinsTheDatedDraftWithItsFigures() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card))
            dao.recordDraft(draft(card, dueOn = null, minimum = 25_000, noticedOn = LocalDate(2030, 11, 20)))
            assertEquals(25_000L, dao.drafts().single().minimumDueMinor)
            dao.recordDraft(draft(card, dueOn = null, minimum = 30_000, noticedOn = LocalDate(2030, 11, 21)))
            assertEquals(2, dao.drafts().size)
        }
    }

    @Test fun aClosingDateAndALaterDueDateMeetOnlyWithinOneCycle() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card, dueOn = null).copy(closingOn = LocalDate(2030, 11, 5)))
            // Last cycle's due date, then the next cycle's, then this one's with another balance.
            dao.recordDraft(draft(card, dueOn = LocalDate(2030, 10, 25), noticedOn = LocalDate(2030, 10, 20)))
            dao.recordDraft(draft(card, dueOn = LocalDate(2030, 12, 25), noticedOn = LocalDate(2030, 12, 2)))
            dao.recordDraft(draft(card, balance = 1))
            assertEquals(4, dao.drafts().size)

            dao.recordDraft(draft(card, dueOn = LocalDate(2030, 11, 26), noticedOn = LocalDate(2030, 11, 20)))
            assertEquals(4, dao.drafts().size)
            assertEquals(LocalDate(2030, 11, 26), dao.drafts().single { it.closingOn != null }.dueOn)
        }
    }

    @Test fun aShortGracePeriodNeverJoinsTwoMonths() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card, dueOn = null, noticedOn = LocalDate(2030, 11, 10)).copy(closingOn = LocalDate(2030, 11, 5)))
            dao.recordDraft(draft(card, dueOn = LocalDate(2030, 12, 12), noticedOn = LocalDate(2030, 12, 6)))
            assertEquals(2, dao.drafts().size)
        }
    }

    @Test fun undoingADismissalJoinsARepeatThatArrivedMeanwhile() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card, minimum = 25_000))
            val dismissed = dao.drafts().single()
            dao.deleteDraft(dismissed.id)
            dao.restoreDraft(dismissed)
            assertEquals(listOf(dismissed), dao.drafts())

            dao.deleteDraft(dismissed.id)
            dao.recordDraft(draft(card))
            dao.restoreDraft(dismissed)
            assertEquals(25_000L, dao.drafts().single().minimumDueMinor)
        }
    }

    @Test fun draftsFollowTheirCard() = runTest {
        withDb { db ->
            val dao = db.cardStatementDao()
            val card = db.card("[TEST] Card")
            dao.recordDraft(draft(card))
            assertFailsWith<IllegalArgumentException> { db.ledgerDao().saveAccount(Account(card, "[TEST] Card", AccountType.WALLET)) }
            val dismissed = dao.drafts().single()
            db.ledgerDao().deleteAccount(card)
            assertTrue(dao.drafts().isEmpty())

            // Undoing a dismissal, or a late notice, must not leave a draft no screen can show.
            assertFailsWith<IllegalArgumentException> { dao.restoreDraft(dismissed) }
            dao.recordDraft(draft(card))
            assertTrue(dao.drafts().isEmpty())
        }
    }
}
