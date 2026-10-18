package ph.notifly.data.share

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharedImageReaderTest {
    @Test
    fun rejectsAuthorityThatResolvesToNoProviderBeforeTouchingTheResolver() = runTest {
        val reader = SharedImageReader(ApplicationProvider.getApplicationContext())
        val error = assertFailsWith<SharedImageRejected> {
            reader.read(Uri.parse("content://0@ph.notifly.unregistered/image.png"))
        }
        // A later rejection ("That file isn't an image.") would mean the URI reached ContentResolver.
        assertEquals("Couldn't open that image.", error.message)
    }
}
