package ph.notifly.domain.source

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.parser.ModelNotificationParser
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.repository.AllowListRepositoryImpl
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.repository.LedgerRepositoryImpl
import ph.notifly.data.share.SharedImageReader
import ph.notifly.data.share.TextRecognizer

private const val AUTHORITY = "test.sender.images"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedImageImportTest {
    class Images : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/png"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File(context!!.cacheDir, "share.png")
            file.outputStream().use { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    @Test fun theSameImageImportsAgainOnlyAfterItsDraftIsDeleted() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = ProviderInfo().apply { authority = AUTHORITY; packageName = "test.sender"; name = Images::class.java.name }
        shadowOf(context.packageManager).addOrUpdateProvider(provider)
        Robolectric.buildContentProvider(Images::class.java).create(provider)
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
        try {
            val store = object : DataStore<Preferences> {
                private val state = MutableStateFlow(emptyPreferences())
                override val data = state
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
            }
            val recognizer = object : TextRecognizer {
                override suspend fun recognize(bitmap: Bitmap) =
                    listOf("[TEST] Fund transfer", "Amount PHP 150.00", "Reference No. TEST000005")
                        .mapIndexed { i, text -> OcrLine(text, 0, i * 20, 200, i * 20 + 10, 1f) }
            }
            val source = AndroidSharedImageSource(context, SharedImageReader(context), recognizer,
                CaptureRepositoryImpl(db.rawCaptureDao()), AllowListRepositoryImpl(db.allowedAppDao()),
                ModelNotificationParser(context, NotificationParser(), asset = "absent_model.json"),
                LedgerRepositoryImpl(db.ledgerDao(), AppPreferences(store)))
            suspend fun share() = source.import("content://$AUTHORITY/share.png")

            assertEquals(SharedImageResult.Drafted(needsAccount = true), share())
            assertEquals(SharedImageResult.Rejected("That image was already imported."), share())
            db.ledgerDao().deleteDraft(db.ledgerDao().drafts().single().id)
            assertEquals(SharedImageResult.Drafted(needsAccount = true), share())
            assertEquals(15_000L, db.ledgerDao().drafts().single().amountMinor)
            assertTrue(db.transactionDao().all().isEmpty())
        } finally { db.close() }
    }
}
