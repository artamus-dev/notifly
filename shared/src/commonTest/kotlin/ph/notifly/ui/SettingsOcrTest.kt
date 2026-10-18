package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.share.AccurateOcrModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsOcrTest {
    private class PreferencesStore : DataStore<Preferences> {
        private val values = MutableStateFlow(emptyPreferences())
        override val data = values
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(values.value).also { values.value = it }
    }

    private class ControlledModel : AccurateOcrModel {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        var staleProgress: ((Int) -> Unit)? = null
        var downloads = 0
        var active = 0
        var maxActive = 0
        var deletes = 0

        override suspend fun download(onProgress: (Int) -> Unit): Boolean {
            val request = ++downloads
            active++
            maxActive = maxOf(maxActive, active)
            try {
                when (request) {
                    1 -> {
                        onProgress(20)
                        staleProgress = onProgress
                        firstStarted.complete(Unit)
                        withContext(NonCancellable) { releaseFirst.await() }
                        onProgress(90)
                    }
                    else -> {
                        onProgress(30)
                        secondStarted.complete(Unit)
                        withContext(NonCancellable) { releaseSecond.await() }
                        onProgress(60)
                    }
                }
                return true
            } finally {
                active--
            }
        }

        override suspend fun delete() { deletes++ }
    }

    @Test fun rapidOnOffOnSerializesRequestsAndIgnoresStaleProgress() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val preferences = AppPreferences(PreferencesStore())
        val model = ControlledModel()
        val settings = SettingsModel(preferences, model)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { settings.state.collect {} }
        try {
            settings.accurateOcr(true)
            runCurrent()
            assertTrue(model.firstStarted.isCompleted)
            assertEquals(20, settings.state.value.ocrProgress)

            settings.accurateOcr(false)
            settings.accurateOcr(true)
            runCurrent()
            assertEquals(1, model.downloads)

            model.releaseFirst.complete(Unit)
            runCurrent()
            assertTrue(model.secondStarted.isCompleted)
            assertEquals(30, settings.state.value.ocrProgress)
            model.staleProgress!!(99)
            runCurrent()
            assertEquals(30, settings.state.value.ocrProgress)

            model.releaseSecond.complete(Unit)
            runCurrent()
            assertEquals(2, model.downloads)
            assertEquals(1, model.maxActive)
            assertEquals(0, model.deletes)
            assertTrue(preferences.accurateOcr.first())
            assertEquals(null, settings.state.value.ocrProgress)
        } finally {
            model.releaseFirst.complete(Unit)
            model.releaseSecond.complete(Unit)
            collector.cancelAndJoin()
            settings.viewModelScope.coroutineContext[Job]!!.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }
}