package ph.notifly.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import okio.Path.Companion.toPath

fun appPreferences(): AppPreferences =
    AppPreferences(PreferenceDataStoreFactory.createWithPath { "${storageDirectory()}/notifly.preferences_pb".toPath() })
