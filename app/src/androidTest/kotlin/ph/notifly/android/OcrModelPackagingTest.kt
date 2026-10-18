package ph.notifly.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.share.OcrModels

/** The packaged app, not the library, decides asset compression; a compressed model breaks `openFd`. */
@RunWith(AndroidJUnit4::class)
class OcrModelPackagingTest {
    @Test fun bundledModelCopiesOutOfTheAppPackage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val copy = File(OcrModels(context).dataPath(), "tessdata/eng.traineddata")
        assertEquals(context.assets.openFd("tessdata/eng.traineddata").use { it.length }, copy.length())
    }
}
