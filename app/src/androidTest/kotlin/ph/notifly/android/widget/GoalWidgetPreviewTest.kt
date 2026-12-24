package ph.notifly.android.widget

import android.appwidget.AppWidgetProviderInfo
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.runComposition
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import ph.notifly.android.MainActivity
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import org.junit.Test
import org.junit.runner.RunWith

/** Captures actual RemoteViews with the synthetic picker fixtures; never reads ledger data. */
@RunWith(AndroidJUnit4::class)
class GoalWidgetPreviewTest {
    @Test fun capturePickerPreviews() = capturePreviews(listOf(1f, 1.3f))

    @Test fun captureDoubleFontRows() = capturePreviews(listOf(2f), setOf("captures", "bills", "planner"))

    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    private fun capturePreviews(scales: List<Float>, only: Set<String>? = null) = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val output = File(target.getExternalFilesDir(null), "goal-widget-evidence").apply { mkdirs() }
        ActivityScenario.launch(MainActivity::class.java).use { host ->
            for ((theme, night) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)) {
                for (scale in scales) {
                    val config = Configuration(target.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                        fontScale = scale
                    }
                    val context = target.createConfigurationContext(config)
                    for ((name, source) in listOf("captures" to CapturesWidget(), "bills" to BillsWidget(), "budget" to BudgetWidget(),
                        "goal" to GoalWidget(), "goals" to GoalsWidget(), "planner" to PlannerWidget())) {
                        if (only != null && name !in only) continue
                        val widget = object : GlanceAppWidget() {
                            override suspend fun provideGlance(context: Context, id: GlanceId) =
                            source.providePreview(context, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
                        }
                        val sizes = listOf("phone" to DpSize(300.dp, 220.dp), "compact" to DpSize(250.dp, 110.dp), "tablet" to DpSize(500.dp, 330.dp)) +
                        if (name in setOf("bills", "budget", "goal")) listOf("strip" to DpSize(250.dp, 40.dp), "short" to DpSize(250.dp, 64.dp), "narrow" to DpSize(110.dp, 110.dp))
                        else if (name != "goals") listOf("narrow" to DpSize(180.dp, 110.dp)) else emptyList()
                        for ((sizeName, size) in sizes) {
                            // Glance's one-shot compose closes the session before a collection adapter can read it.
                            widget.runComposition(context, sizes = listOf(size)).take(1).collect { remote ->
                                val density = context.resources.displayMetrics.density
                                val width = (size.width.value * density).toInt()
                                val height = (size.height.value * density).toInt()
                                lateinit var view: View
                                host.onActivity { activity ->
                                    // RemoteViews refuses collection adapters unless the apply parent is a widget host.
                                    val widgetHost = AppWidgetHostView(context)
                                    view = remote.apply(context, widgetHost)
                                    widgetHost.addView(view, ViewGroup.LayoutParams(width, height))
                                    activity.setContentView(widgetHost, ViewGroup.LayoutParams(width, height))
                                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                                    view.layout(0, 0, width, height)
                                }
                                // Collection adapters bind after attachment; an immediate draw silently produces blank lists.
                                fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
                                (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
                                var ready = name !in setOf("captures", "bills", "planner") || (name == "bills" && size.height < 110.dp)
                                val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
                                while (!ready && android.os.SystemClock.elapsedRealtime() < deadline) {
                                    instrumentation.waitForIdleSync()
                                    host.onActivity {
                                        val lists = descendants(view).filterIsInstance<AdapterView<*>>()
                                        ready = lists.isNotEmpty() && lists.all { (it.adapter?.count ?: 0) > 0 }
                                    }
                                    if (!ready) delay(50)
                                }
                                check(ready) { "$name $sizeName $theme $scale: collection rows did not attach: " +
                                    descendants(view).take(24).joinToString { child ->
                                        "${child.javaClass.simpleName} ${child.width}x${child.height}" +
                                        if (child is AdapterView<*>) " count=${child.adapter?.count} children=${child.childCount}" else ""
                                    } }
                                host.onActivity {
                                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                                    view.layout(0, 0, width, height)
                                    if (scale == 2f) {
                                        val labels = descendants(view).filterIsInstance<TextView>()
                                            .filter { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 && it.text.isNotEmpty() }
                                        check(labels.isNotEmpty()) { "$name $sizeName: no rendered text" }
                                        for (label in labels) {
                                            val layout = checkNotNull(label.layout)
                                            // The layout also measures lines past maxLines, which are never drawn.
                                            val lineBottom = layout.getLineBottom(minOf(layout.lineCount, label.maxLines) - 1) + label.compoundPaddingTop
                                            check(lineBottom + label.compoundPaddingBottom <= label.height) {
                                                "$name $sizeName $theme: '${label.text}' needs $lineBottom, height=${label.height}"
                                            }
                                            var bottom = lineBottom + label.top
                                            var parent = label.parent
                                            // A list viewport may clip a partially visible item; its own row must not clip text.
                                            while (parent is View && parent !is AdapterView<*> && parent !== view) {
                                                check(bottom <= parent.height) {
                                                    "$name $sizeName $theme: '${label.text}' clipped by ${parent.javaClass.simpleName}: $bottom/${parent.height}"
                                                }
                                                bottom += parent.top
                                                parent = parent.parent
                                            }
                                        }
                                    }
                                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                    view.draw(Canvas(bitmap))
                                    File(output, "$name-$sizeName-$theme-$scale.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                    bitmap.recycle()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
