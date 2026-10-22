package ph.notifly.android.widget

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Captures actual RemoteViews with the synthetic picker fixtures; never reads ledger data. */
@RunWith(AndroidJUnit4::class)
class GoalWidgetPreviewTest {
    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    @Test fun capturePickerPreviews() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val output = File(target.getExternalFilesDir(null), "goal-widget-evidence").apply { mkdirs() }
        for ((theme, night) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)) {
        val config = Configuration(target.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            fontScale = if (theme == "dark") 1.3f else 1f
        }
        val context = target.createConfigurationContext(config)
        for ((name, source) in listOf("goal" to GoalWidget(), "goals" to GoalsWidget())) {
            val widget = object : GlanceAppWidget() {
                override suspend fun provideGlance(context: Context, id: GlanceId) =
                    source.providePreview(context, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            }
            for ((sizeName, size) in listOf("phone" to DpSize(300.dp, 220.dp), "compact" to DpSize(250.dp, 110.dp), "tablet" to DpSize(500.dp, 330.dp))) {
                val remote = widget.compose(context, size = size)
                instrumentation.runOnMainSync {
                    val view = remote.apply(context, null)
                    val density = context.resources.displayMetrics.density
                    val width = (size.width.value * density).toInt()
                    val height = (size.height.value * density).toInt()
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, width, height)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(output, "$name-$sizeName-$theme.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
            }
        }
        }
    }
}
