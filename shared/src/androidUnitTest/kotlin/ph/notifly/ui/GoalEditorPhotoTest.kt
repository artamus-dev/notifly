package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ph.notifly.data.local.AppPreferences
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GoalEditorPhotoTest {
    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun pickedAndRemovedPhotosUpdateTheEditorState() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transactions = DemoTransactions()
            val model = GoalEditorModel(DemoGoals(), DemoLedger(transactions), preferences(), 0)
            runCurrent()
            assertFalse(model.state.value.photoEdited)
            val picked = byteArrayOf(1, 2, 3)
            model.photoPicked(picked)
            assertContentEquals(picked, model.state.value.photo)
            assertTrue(model.state.value.photoEdited)
            model.photoPicked(null)
            assertContentEquals(picked, model.state.value.photo)
            model.removePhoto()
            assertNull(model.state.value.photo)
            assertTrue(model.state.value.photoEdited)
            model.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
}
