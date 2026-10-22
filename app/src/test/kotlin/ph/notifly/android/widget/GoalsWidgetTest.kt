package ph.notifly.android.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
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
        val statuses = listOf("Trip to Cebu", "Emergency fund", "New laptop").mapIndexed { i, name ->
            val goal = Goal(id = i.toLong(), name = name, targetMinor = 5_000_000,
                plan = GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 250_000, createdAt = now, startedOn = day)
            GoalStatus(goal, listOf(GoalEntry(goalId = goal.id, kind = GoalEntryKind.SET_ASIDE,
                amountMinor = 1_800_000, on = day, createdAt = now)), null, day)
        }
        for ((name, rows, quiet) in listOf(Triple("goals", statuses, false), Triple("empty", emptyList(), false), Triple("private", statuses, true))) {
            val widget = object : GlanceAppWidget() {
                override suspend fun provideGlance(context: Context, id: GlanceId) {
                    val colors = schemes(context, Appearance())
                    provideContent { WidgetTheme(colors) { GoalsBody(rows, quiet, colors) } }
                }
            }
            for (height in listOf(110, 220, 330)) {
                val views = widget.compose(context, size = DpSize(300.dp, height.dp)).apply(context, null)
                fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
                    (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
                val labels = descendants(views).filterIsInstance<TextView>().map { it.text.toString() }
                when (name) {
                    "private" -> assertEquals(listOf("Notifly", "Open app to view"), labels)
                    "empty" -> assertTrue("Add a goal in Notifly" in labels)
                    else -> assertEquals(statuses.take(visibleGoalCount(height.toFloat())).map { it.goal.name }, labels.filter { it in statuses.map { s -> s.goal.name } })
                }
            }
        }
    }
}
