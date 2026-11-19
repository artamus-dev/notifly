package ph.notifly.android.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.ui.BudgetWidgetConfig
import ph.notifly.ui.PlannerState
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import ph.notifly.ui.theme.schemeFor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLayoutTest {
    private val day = LocalDate(2026, 11, 6)
    private val config = BudgetWidgetConfig(BudgetCadence.MONTHLY, LocalDate(2026, 11, 1), 1_500_000)

    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    private fun render(width: Int, height: Int, appearance: Appearance = Appearance(), content: @Composable (Schemes) -> Unit): View = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val widget = object : GlanceAppWidget() {
            override val sizeMode = SizeMode.Exact
            override suspend fun provideGlance(context: Context, id: GlanceId) {
                val colors = schemes(context, appearance)
                provideContent { WidgetTheme(colors) { content(colors) } }
            }
        }
        widget.compose(context, size = DpSize(width.dp, height.dp)).apply(context, null).also { view ->
            val density = context.resources.displayMetrics.density
            view.measure(View.MeasureSpec.makeMeasureSpec((width * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((height * density).toInt(), View.MeasureSpec.EXACTLY))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
    }

    private fun descendants(view: View): List<View> = if (view.visibility != View.VISIBLE) emptyList() else listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    private fun assertTextFits(root: View) {
        val labels = descendants(root).filterIsInstance<TextView>()
        assertTrue(labels.isNotEmpty())
        for (label in labels) {
            var bottom = label.bottom
            var parent = label.parent
            while (parent is View && parent !== root) { bottom += parent.top; parent = parent.parent }
            assertTrue(label.height > 0 && bottom <= root.height, "'${label.text}' clipped at $bottom/${root.height}")
            assertTrue(label.layout == null || label.layout.getLineBottom(label.layout.lineCount - 1) <= label.height,
                "'${label.text}' text ${label.layout?.getLineBottom((label.layout?.lineCount ?: 1) - 1)} exceeds height ${label.height}")
        }
    }

    @Test fun planningWidgetMetadataAndBudgetCentsUseTheOpaqueContainerForeground() {
        for (palette in NotiflyPalette.entries.filter { it != NotiflyPalette.Wallpaper }) {
            for (dark in listOf(false, true)) {
                val appearance = Appearance(palette, if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                val data = BudgetData(emptyList(), emptyList(), null, Look(appearance, false))
                val budget = render(250, 170, appearance) { colors -> Budget(config, data, day, colors,
                    open(ApplicationProvider.getApplicationContext(), "insights")) }
                val goal = render(250, 110, appearance) { colors -> GoalsBody(emptyList(), false, colors) }
                val planner = render(250, 110, appearance) { colors -> PlannerBody(PlannerState(), false, colors) }
                val expected = schemeFor(palette, dark).onPrimaryContainer.toArgb()
                for (root in listOf(budget, goal, planner)) {
                    val labels = descendants(root).filterIsInstance<TextView>()
                    assertTrue(labels.isNotEmpty())
                    labels.forEach { assertEquals(expected, it.currentTextColor, "$palette dark=$dark: ${it.text}") }
                }
                assertTrue(descendants(budget).filterIsInstance<TextView>().any { it.text.toString() == "₱15,000.00" })
            }
        }
    }

    @Test fun oneRowBudgetsAndPrivateStatesFitAtNormalAndLargeText() {
        try {
            for (scale in listOf(1f, 1.3f)) {
                RuntimeEnvironment.setFontScale(scale)
                for (height in listOf(40, 64, 110)) {
                    val data = BudgetData(emptyList(), emptyList(), null, Look(Appearance(), false))
                    val budget = render(250, height) { colors -> Budget(config, data, day, colors,
                        open(ApplicationProvider.getApplicationContext(), "insights")) }
                    assertTextFits(budget)
                    if (height == 40) {
                        assertFalse(descendants(budget).any { it is ProgressBar })
                        assertFalse(descendants(budget).filterIsInstance<TextView>().any { "days to go" in it.text })
                    }
                    val hidden = render(250, height) { PrivateWidget() }
                    assertTextFits(hidden)
                    assertEquals(if (height < 64 || (scale > 1.15f && height < 110)) listOf("Notifly · Open app to view") else listOf("Notifly", "Open app to view"),
                        descendants(hidden).filterIsInstance<TextView>().map { it.text.toString() })
                }
            }
        } finally { RuntimeEnvironment.setFontScale(1f) }
    }

    @Test fun setupAndMissingScheduleStayReachableInTheStrip() {
        for (height in listOf(40, 64)) {
            for (selected in listOf(null, config.copy(cadence = BudgetCadence.PAY_SCHEDULE))) {
                val root = render(250, height) { colors -> Budget(selected,
                    BudgetData(emptyList(), emptyList(), null, Look(Appearance(), false)), day, colors,
                    open(ApplicationProvider.getApplicationContext(), "insights")) }
                assertTextFits(root)
                assertTrue(descendants(root).filterIsInstance<TextView>().any { "Tap to set it up" in it.text || "tap to fix" in it.text })
            }
        }
    }

    @Test fun narrowBudgetsKeepEveryCentavoOrOfferToOpenTheApp() {
        try {
            for (scale in listOf(1f, 1.3f)) {
                RuntimeEnvironment.setFontScale(scale)
                for (limit in listOf(865_000L, 123_456_789L, Long.MAX_VALUE)) {
                    val root = render(110, 40) { colors -> Budget(config.copy(limitMinor = limit),
                        BudgetData(emptyList(), emptyList(), null, Look(Appearance(), false)), day, colors,
                        open(ApplicationProvider.getApplicationContext(), "insights")) }
                    assertTextFits(root)
                    val label = descendants(root).filterIsInstance<TextView>().single()
                    assertTrue(label.text.toString() == ph.notifly.ui.money(limit) || label.text.toString() == "Open app")
                    assertEquals(0, label.layout.getEllipsisCount(0), "${label.text} at scale $scale")
                }
            }
        } finally { RuntimeEnvironment.setFontScale(1f) }
    }
}
