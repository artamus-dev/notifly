package ph.notifly.android.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalEntry
import ph.notifly.domain.model.GoalEntryKind
import ph.notifly.domain.model.GoalPlan
import ph.notifly.domain.model.GoalStatus
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoalsWidgetTest {
    @Test fun progressUsesRoundedEndsGapAndStopInBothDirections() {
        for (rtl in listOf(false, true)) {
            for (progress in listOf(0f, 0.36f, 1f)) {
                val active = goalProgressMask(progress, 100, 4, false, rtl)
                val track = goalProgressMask(progress, 100, 4, true, rtl)
                fun filled(bitmap: android.graphics.Bitmap, x: Int) = android.graphics.Color.alpha(bitmap.getPixel(if (rtl) 99 - x else x, 2)) > 0
                assertTrue(filled(active, 97)) // Stop marker remains at the end.
                assertEquals(progress > 0f, filled(active, 10))
                assertEquals(progress < 1f, filled(track, 70))
                if (progress < 1f) assertEquals(41, android.graphics.Color.alpha(track.getPixel(if (rtl) 29 else 70, 2)))
                if (progress == 0.36f) {
                    assertTrue(filled(active, 34))
                    assertTrue(!filled(active, 38) && !filled(track, 38))
                    assertTrue(filled(track, 42))
                }
                active.recycle()
                track.recycle()
            }
        }
    }

    @Test fun rowLimitFitsEachSupportedHeight() {
        assertEquals(1, visibleGoalCount(110f))
        assertEquals(3, visibleGoalCount(220f))
        assertEquals(5, visibleGoalCount(330f))
        assertEquals(1, visibleGoalCount(0f))
    }

    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    @Test fun activeListEmptyAndPrivateRenderWithoutLeaking() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val day = LocalDate(2026, 10, 22)
        val now = Instant.fromEpochMilliseconds(0)
        val names = listOf("Trip to Cebu", "Emergency fund", "New laptop", "Wedding", "Car down payment")
        val statuses = names.mapIndexed { i, name ->
            val goal = Goal(id = i.toLong(), name = name, targetMinor = 5_000_000,
                plan = GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 250_000, createdAt = now, startedOn = day)
            GoalStatus(goal, listOf(GoalEntry(goalId = goal.id, kind = GoalEntryKind.SET_ASIDE,
                amountMinor = 1_800_000, on = day, createdAt = now)), null, day)
        }
        fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
            (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
        fun bottomIn(root: View, view: View): Int {
            var bottom = view.bottom
            var parent = view.parent
            while (parent is View && parent !== root) { bottom += parent.top; parent = parent.parent }
            return bottom
        }
        try {
            for (fontScale in listOf(1f, 1.3f)) {
                RuntimeEnvironment.setFontScale(fontScale)
                for ((name, rows, quiet) in listOf(Triple("goals", statuses, false), Triple("empty", emptyList(), false), Triple("private", statuses, true))) {
                    val widget = object : GlanceAppWidget() {
                        override suspend fun provideGlance(context: Context, id: GlanceId) {
                            val colors = schemes(context, Appearance())
                            provideContent { WidgetTheme(colors) { GoalsBody(rows, quiet, colors) } }
                        }
                    }
                    for (height in listOf(110, 220, 330)) {
                        val views = widget.compose(context, size = DpSize(300.dp, height.dp)).apply(context, null)
                        val density = context.resources.displayMetrics.density
                        val widthPx = (300 * density).toInt()
                        val heightPx = (height * density).toInt()
                        views.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                        views.layout(0, 0, widthPx, heightPx)
                        val labels = descendants(views).filterIsInstance<TextView>().map { it.text.toString() }
                        val case = "$name at ${height}dp, font scale $fontScale"
                        when (name) {
                            "private" -> assertEquals(listOf("Notifly", "Open app to view"), labels, case)
                            "empty" -> assertTrue("Add a goal in Notifly" in labels, case)
                            else -> {
                                val shown = statuses.take(visibleGoalCount(height / fontScale)).map { it.goal.name }
                                assertEquals(shown, labels.filter { it in names }, case)
                                val lastName = descendants(views).filterIsInstance<TextView>().last { it.text.toString() == shown.last() }
                                val lastProgress = descendants(views).filterIsInstance<ImageView>().last()
                                for (view in listOf(lastName, lastProgress)) {
                                    assertTrue(view.height > 0, "$case: last row collapsed")
                                    assertTrue(bottomIn(views, view) <= heightPx, "$case: last row clipped")
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    @Test fun singleGoalFitsEverySizeWithAndWithoutCover() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val day = LocalDate(2026, 10, 22)
        val goal = Goal(id = 1, name = "Trip to Cebu", targetMinor = 5_000_000, plan = GoalPlan.BY_CONTRIBUTION,
            perCadenceMinor = 250_000, createdAt = Instant.fromEpochMilliseconds(0), startedOn = day)
        val status = GoalStatus(goal, listOf(GoalEntry(goalId = 1, kind = GoalEntryKind.SET_ASIDE,
            amountMinor = 1_800_000, on = day, createdAt = Instant.fromEpochMilliseconds(0))), null, day)
        val photo = android.graphics.Bitmap.createBitmap(10, 10, android.graphics.Bitmap.Config.ARGB_8888)
        fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
            (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
        for (cover in listOf(photo, null)) {
            val widget = object : GlanceAppWidget() {
                override val sizeMode = androidx.glance.appwidget.SizeMode.Exact
                override suspend fun provideGlance(context: Context, id: GlanceId) {
                    val colors = schemes(context, Appearance())
                    provideContent { WidgetTheme(colors) { GoalBody(1, status, cover, false, colors, open(context, "goals")) } }
                }
            }
            for ((w, h) in listOf(110 to 110, 160 to 110, 250 to 40, 250 to 64, 250 to 110, 250 to 170, 250 to 220)) {
                val views = widget.compose(context, size = DpSize(w.dp, h.dp)).apply(context, null)
                val density = context.resources.displayMetrics.density
                val widthPx = (w * density).toInt()
                val heightPx = (h * density).toInt()
                views.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                views.layout(0, 0, widthPx, heightPx)
                val labels = descendants(views).filterIsInstance<TextView>().map { it.text.toString() }
                val case = "${w}x$h cover=${cover != null}"
                assertTrue("Trip to Cebu" in labels && "36%" in labels, case)
                assertEquals(h >= 110 && (w >= 180 || cover != null && w >= 160), labels.any { it.endsWith("set aside") }, case)
                val covers = descendants(views).filterIsInstance<ImageView>().filter {
                    it.drawable is android.graphics.drawable.BitmapDrawable && it.height >= (24 * density).toInt()
                }
                assertEquals(cover != null && w >= 160, covers.isNotEmpty(), "$case: cover visibility")
                for (view in descendants(views).filter { h >= 110 && (it is TextView || it is ImageView) }) {
                    var bottom = view.bottom
                    var parent = view.parent
                    while (parent is View && parent !== views) { bottom += parent.top; parent = parent.parent }
                    assertTrue(view.height > 0, "$case: content collapsed")
                    assertTrue(bottom <= heightPx, "$case: content clipped")
                }
            }
        }
    }
}
