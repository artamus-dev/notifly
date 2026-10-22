package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import kotlin.test.*

class SetupGuideTest {
    private fun step(p: SetupProgress, id: SetupStepId) = p.steps.single { it.id == id }

    @Test fun freshInstallHasEveryStepOpenInGuideOrder() {
        val p = setupProgress(SetupFacts(), emptySet(), emptySet())
        assertEquals(SetupStepId.entries.size, p.total)
        assertEquals(0, p.done)
        assertEquals(SetupStepId.ACCESS, p.next?.id)
        assertFalse(p.settled)
    }

    @Test fun realStateTicksCheckableStepsAndReadingTicksTheRest() {
        val facts = SetupFacts(accessOn = true, listeningApps = 2, accounts = 1, unlinkedFinanceApps = 1, bills = 1, pinSet = true)
        val p = setupProgress(facts, setOf("REVIEW"), emptySet())
        assertTrue(step(p, SetupStepId.ACCESS).done)
        assertTrue(step(p, SetupStepId.APPS).done)
        assertFalse(step(p, SetupStepId.ACCOUNTS).done, "an app without an account keeps the step open")
        assertTrue(step(p, SetupStepId.BILL).done)
        assertTrue(step(p, SetupStepId.PIN).done)
        assertTrue(step(p, SetupStepId.REVIEW).done)
        assertFalse(step(p, SetupStepId.BUDGET).done, "reading never ticks a checkable step")
        assertEquals(SetupStepId.BACKGROUND, p.next?.id)
    }

    @Test fun skippedStepsLeaveTheCountUntilTheFeatureIsUsed() {
        val skipped = setOf("DEBT", "GOAL")
        val before = setupProgress(SetupFacts(), emptySet(), skipped)
        assertEquals(SetupStepId.entries.size - 2, before.total)
        assertTrue(step(before, SetupStepId.DEBT).skipped)
        val after = setupProgress(SetupFacts(debts = 1), emptySet(), skipped)
        assertTrue(step(after, SetupStepId.DEBT).done)
        assertFalse(step(after, SetupStepId.DEBT).skipped)
        assertEquals(SetupStepId.entries.size - 1, after.total)
    }

    @Test fun settledWhenEveryStepIsDoneOrSkipped() {
        val explainOnly = SetupStepId.entries.filterNot { it.checkable }.map { it.name }.toSet()
        val checkable = SetupStepId.entries.filter { it.checkable }.map { it.name }.toSet()
        val p = setupProgress(SetupFacts(), explainOnly, checkable)
        assertTrue(p.settled)
        assertEquals("All set", setupSummary(p))
    }

    @Test fun skipAndReadSetsRoundTripThroughPreferences() = runTest {
        val data = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data = data
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val preferences = AppPreferences(store)
        preferences.setSetupStepSkipped("DEBT", true)
        preferences.setSetupStepSkipped("GOAL", true)
        preferences.setSetupStepSkipped("DEBT", false)
        preferences.markSetupStepRead("REVIEW")
        preferences.markSetupStepRead("REVIEW")
        assertEquals(setOf("GOAL"), preferences.setupGuideSkipped.first())
        assertEquals(setOf("REVIEW"), preferences.setupGuideRead.first())
        assertFalse(preferences.setupGuideDismissed.first())
        assertFalse(preferences.setupGuideTour.first())
        assertFalse(preferences.backup().contains("setup_guide"), "guide progress stays on the device")
    }
}
