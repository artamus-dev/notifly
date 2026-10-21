package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ManualOnboardingTest {
    @Test fun choosingManualEntryCompletesOnboardingAndOpensAccountCreation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data = data
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val preferences = AppPreferences(store)
        val model = OnboardingModel(preferences)
        val route = async(UnconfinedTestDispatcher(testScheduler)) { model.events.first() }
        try {
            model.finish(manual = true)
            runCurrent()
            assertTrue(preferences.onboardingComplete.first())
            assertEquals(UiEvent.Navigate("account/0"), route.await())
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
}
