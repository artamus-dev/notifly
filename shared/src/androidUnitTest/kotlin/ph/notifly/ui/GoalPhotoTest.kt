package ph.notifly.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBitmapFactory
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AndroidGoalPhotoTest {
    @Test fun validImagesAreResizedAndMalformedImagesRejected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("goal-photo", ".jpg", context.cacheDir)
        try {
            val image = Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            image.recycle()
            val encoded = assertNotNull(encodeGoalPhoto(context, Uri.fromFile(file)))
            val resized = assertNotNull(BitmapFactory.decodeByteArray(encoded, 0, encoded.size))
            assertEquals(720, resized.width)
            assertEquals(360, resized.height)
            resized.recycle()

            ShadowBitmapFactory.setAllowInvalidImageData(false)
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertNull(encodeGoalPhoto(context, Uri.fromFile(file)))
        } finally { file.delete() }
    }
}
