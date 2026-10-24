package ph.notifly.android.widget

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoalCoverTest {
    private fun wide(): Bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).also { b ->
        for (x in 0 until 200) for (y in 0 until 100) b.setPixel(x, y, if (x < 50) Color.RED else if (x < 150) Color.GREEN else Color.BLUE)
    }

    @Test fun coverIsSquareWithRoundedCorners() {
        val cover = roundedCover(wide(), 60, 12f)
        assertEquals(60, cover.width)
        assertEquals(60, cover.height)
        for ((x, y) in listOf(0 to 0, 59 to 0, 0 to 59, 59 to 59)) assertEquals(0, Color.alpha(cover.getPixel(x, y)))
        assertEquals(255, Color.alpha(cover.getPixel(30, 0)))
        assertEquals(255, Color.alpha(cover.getPixel(0, 30)))
    }

    @Test fun coverIsCenterCroppedNotStretched() {
        val cover = roundedCover(wide(), 60, 12f)
        assertEquals(Color.GREEN, cover.getPixel(2, 30))
        assertEquals(Color.GREEN, cover.getPixel(57, 30))
        assertTrue(Color.alpha(cover.getPixel(30, 30)) == 255)
    }
}
