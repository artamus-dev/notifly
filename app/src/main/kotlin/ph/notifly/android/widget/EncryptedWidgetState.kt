package ph.notifly.android.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import java.io.File
import ph.notifly.data.local.encryptedPreferencesStore

/** Preserve each widget's configuration while migrating its private file to authenticated encryption. */
internal object EncryptedWidgetState : GlanceStateDefinition<Preferences> {
    override fun getLocation(context: Context, fileKey: String) = File(context.filesDir, "datastore/$fileKey.encrypted")
    override suspend fun getDataStore(context: Context, fileKey: String): DataStore<Preferences> =
        encryptedPreferencesStore(context, getLocation(context, fileKey), PreferencesGlanceStateDefinition.getLocation(context, fileKey))
}
