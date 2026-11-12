package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.MerchantRuleRepositoryImpl
import ph.notifly.domain.model.MerchantMatch
import ph.notifly.domain.model.MerchantRule
import ph.notifly.domain.model.MerchantRuleSource
import ph.notifly.domain.model.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MerchantRulePersistenceTest {
    private class Fixture(val db: AppDatabase, val food: CategoryEntity, val transport: CategoryEntity,
        val salary: CategoryEntity, val other: CategoryEntity)

    private suspend fun withFixture(block: suspend (Fixture) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val all = db.ledgerDao().categories()
            block(Fixture(db, all.first { it.name == "Food" }, all.first { it.name == "Transport" },
                all.first { it.name == "Salary" && it.type == "INCOME" }, all.first { it.name == "Other" && it.type == "EXPENSE" }))
        } finally { db.close() }
    }

    private fun tx(title: String, category: CategoryEntity, status: String = "CONFIRMED", type: String = "EXPENSE",
        id: Long = 0, note: String = "") = TransactionEntity(id = id, title = title, amountMinor = 1_000, currency = "PHP", type = type,
        status = status, category = category.name, occurredAtMillis = 1_000, sourceApp = null, captureId = null, note = note,
        accountId = 1, categoryId = category.id)

    private fun settledRule(pattern: String, category: CategoryEntity, type: TransactionType = TransactionType.EXPENSE) =
        MerchantRule(pattern = pattern, match = MerchantMatch.EXACT, type = type, categoryId = category.id,
            source = MerchantRuleSource.LEARNED, settled = true, candidateId = category.id, streak = 2, learnedAtMillis = 1)

    private suspend fun capture(f: Fixture, title: String, type: String, amountMinor: Long, fingerprint: String) {
        f.db.rawCaptureDao().recordDraft(
            RawCaptureEntity(sourceApp = "Sample App", capturedAtMillis = 1_000, body = null, result = "PARSED",
                matchedAmount = null, matchedDirection = null, reason = "Parsed", fingerprint = fingerprint),
            CapturedDraftEntity(captureId = null, title = title, amountMinor = amountMinor, type = type,
                inbound = type == "INCOME", occurredAtMillis = 1_000, sourceApp = "test.app", accountId = 1, toAccountId = null, accountHint = null))
    }

    @Test fun twoConfirmationsSettleOneLearnedRuleAndOneLeavesAHiddenCandidate() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            dao.saveLocally(tx("Sample Diner", f.food))
            val candidate = dao.merchantRules("EXPENSE").single().toDomain()
            assertEquals(false, candidate.settled)
            assertNull(candidate.learnedAtMillis)
            assertEquals(false, candidate.visible)
            dao.saveLocally(tx("Sample Diner", f.food))
            val rule = dao.merchantRules("EXPENSE").single().toDomain()
            assertEquals(MerchantRuleSource.LEARNED, rule.source)
            assertEquals("sample diner", rule.pattern)
            assertEquals(f.food.id, rule.categoryId)
            assertTrue(rule.settled)
            assertNotNull(rule.learnedAtMillis)
        }
    }

    @Test fun confirmingWithOtherNeverCreatesASettledRule() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            dao.saveLocally(tx("Sample Diner", f.other))
            dao.saveLocally(tx("Sample Diner", f.other))
            assertEquals(emptyList(), dao.merchantRules("EXPENSE"))
            dao.saveLocally(tx("Sample Cafe", f.food))
            dao.saveLocally(tx("Sample Cafe", f.other))
            dao.saveLocally(tx("Sample Cafe", f.food))
            assertEquals(false, dao.merchantRules("EXPENSE").single().settled)
        }
    }

    @Test fun editingOnlyTheNoteOfAConfirmedRowDoesNotAdvanceTheStreak() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            val id = dao.saveLocally(tx("Sample Diner", f.food))
            dao.saveLocally(tx("Sample Diner", f.food, id = id, note = "Edited"))
            val rule = dao.merchantRules("EXPENSE").single().toDomain()
            assertEquals(false, rule.settled)
            assertEquals(1, rule.streak)
        }
    }

    @Test fun savingAnUnconfirmedRowDoesNotLearn() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            dao.saveLocally(tx("Sample Diner", f.food, status = "NEEDS_REVIEW"))
            dao.saveLocally(tx("Sample Diner", f.food, status = "NEEDS_REVIEW"))
            assertEquals(emptyList(), dao.merchantRules("EXPENSE"))
        }
    }

    @Test fun settledRuleOverridesTheAppCategoryOnAMerchantCapture() = runTest {
        withFixture { f ->
            f.db.allowedAppDao().upsert(AllowedAppEntity("test.app", "Sample App", "Other", true, categoryId = f.transport.id))
            f.db.transactionDao().putMerchantRule(settledRule("sample diner", f.food).toEntity())
            capture(f, "SAMPLE  Diner.", "EXPENSE", 1_000, "rule-expense")
            val row = f.db.transactionDao().observeAll().first().single()
            assertEquals("NEEDS_REVIEW", row.status)
            assertEquals(f.food.id, row.categoryId)
            assertEquals("Food", row.category)
        }
    }

    @Test fun settledIncomeRulePrefillsAnIncomeCapture() = runTest {
        withFixture { f ->
            f.db.transactionDao().putMerchantRule(settledRule("sample diner", f.salary, TransactionType.INCOME).toEntity())
            capture(f, "Sample Diner", "INCOME", 2_000, "rule-income")
            val row = f.db.transactionDao().observeAll().first().single()
            assertEquals(f.salary.id, row.categoryId)
            assertEquals("NEEDS_REVIEW", row.status)
        }
    }

    @Test fun fallbackTitleCaptureKeepsTheAppCategory() = runTest {
        withFixture { f ->
            f.db.allowedAppDao().upsert(AllowedAppEntity("test.app", "Sample App", "Other", true, categoryId = f.transport.id))
            f.db.transactionDao().putMerchantRule(settledRule("payment from sample diner", f.food).toEntity())
            capture(f, "Payment from Sample Diner", "EXPENSE", 3_000, "rule-fallback")
            assertEquals(f.transport.id, f.db.transactionDao().observeAll().first().single().categoryId)
        }
    }

    @Test fun deletingAReferencedCategoryLeavesTheRuleInert() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            dao.putMerchantRule(settledRule("sample diner", f.transport).toEntity())
            assertEquals(f.transport.id, dao.ruleCategoryId("Sample Diner", "EXPENSE"))
            f.db.ledgerDao().deleteCategory(f.transport.id, null)
            assertEquals(1, dao.merchantRules("EXPENSE").size)
            assertNull(dao.ruleCategoryId("Sample Diner", "EXPENSE"))
        }
    }

    @Test fun handSetRuleReplacesALearnedRuleWithTheSamePattern() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            dao.putMerchantRule(settledRule("sample diner", f.food).toEntity())
            val repository = MerchantRuleRepositoryImpl(dao, f.db)
            repository.save(MerchantRule(pattern = "sample diner", match = MerchantMatch.EXACT, type = TransactionType.EXPENSE,
                categoryId = f.transport.id, source = MerchantRuleSource.MANUAL))
            val rule = dao.merchantRules("EXPENSE").single().toDomain()
            assertEquals(MerchantRuleSource.MANUAL, rule.source)
            assertEquals(f.transport.id, rule.categoryId)
        }
    }

    @Test fun savingARuleWithACategoryOfTheOtherTypeIsRejected() = runTest {
        withFixture { f ->
            val repository = MerchantRuleRepositoryImpl(f.db.transactionDao(), f.db)
            assertFailsWith<IllegalArgumentException> {
                repository.save(MerchantRule(pattern = "sample diner", match = MerchantMatch.EXACT, type = TransactionType.EXPENSE,
                    categoryId = f.salary.id, source = MerchantRuleSource.MANUAL))
            }
            assertEquals(emptyList(), f.db.transactionDao().merchantRules("EXPENSE"))
        }
    }

    @Test fun applyToWaitingChangesOnlyMatchingRowsThatNeedReview() = runTest {
        withFixture { f ->
            val dao = f.db.transactionDao()
            val waiting = dao.upsert(tx("Sample Diner", f.other, status = "NEEDS_REVIEW"))
            val sameAlready = dao.upsert(tx("sample diner", f.transport, status = "NEEDS_REVIEW"))
            val otherMerchant = dao.upsert(tx("Sample Diner Branch", f.other, status = "NEEDS_REVIEW"))
            val confirmed = dao.upsert(tx("Sample Diner", f.food))
            val rule = MerchantRule(pattern = "sample diner", match = MerchantMatch.EXACT, type = TransactionType.EXPENSE,
                categoryId = f.transport.id, source = MerchantRuleSource.MANUAL)
            val repository = MerchantRuleRepositoryImpl(dao, f.db)
            val preview = repository.preview(rule)
            assertEquals(1, preview.confirmed)
            assertEquals(1, preview.waiting)
            assertEquals(1, repository.applyToWaiting(rule))
            assertEquals(f.transport.id, dao.byId(waiting)!!.categoryId)
            assertEquals("Transport", dao.byId(waiting)!!.category)
            assertEquals(f.transport.id, dao.byId(sameAlready)!!.categoryId)
            assertEquals(f.other.id, dao.byId(otherMerchant)!!.categoryId)
            assertEquals(f.food.id, dao.byId(confirmed)!!.categoryId)
            assertEquals(0, repository.applyToWaiting(rule))
        }
    }
}
