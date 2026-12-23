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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.Todo
import ph.notifly.domain.model.TodoKind
import ph.notifly.domain.model.TodoPeriod
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.PlannerState
import ph.notifly.ui.figure
import ph.notifly.ui.plannerState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlannerWidgetTest {
    private val day = LocalDate(2026, 11, 3)
    private val epoch = Instant.fromEpochMilliseconds(0)
    private val todos = listOf(
        Todo(1, "[TEST] Monthly promo", TodoPeriod.MONTHLY, TodoKind.SPEND_COUNT, categoryId = 1, targetCount = 5, startedOn = day, createdAt = epoch),
        Todo(2, "[TEST] Daily done", TodoPeriod.DAILY, doneFor = day, startedOn = day, createdAt = epoch),
        Todo(3, "[TEST] Daily open", TodoPeriod.DAILY, startedOn = day, createdAt = epoch),
    )
    private val rows = listOf(Transaction(id = 1, title = "[TEST] fuel", amountMinor = 60_000, type = TransactionType.EXPENSE,
        status = TransactionStatus.CONFIRMED, category = "", categoryId = 1, occurredAt = day.atStartOfDayIn(TimeZone.currentSystemDefault()),
        sourceApp = null, captureId = null, accountId = 1))

    private fun state(hidden: Boolean) = plannerState(todos, emptyList(), rows, listOf(Category(1, "[TEST] Fuel", TransactionType.EXPENSE)),
        emptyList(), hidden, day, emptyMap())

    @Test fun rowsGroupByPeriodWithOpenItemsFirstAndSkipEmptyPeriods() {
        val widgetRows = plannerWidgetRows(state(hidden = false))
        assertEquals(listOf(
            PlannerWidgetRow.Heading(TodoPeriod.DAILY, done = 1, total = 2),
            "[TEST] Daily open", "[TEST] Daily done",
            PlannerWidgetRow.Heading(TodoPeriod.MONTHLY, done = 0, total = 1),
            "[TEST] Monthly promo",
        ), widgetRows.map { if (it is PlannerWidgetRow.Item) it.progress.todo.title else it })
        assertEquals(widgetRows.size, widgetRows.map { it.id }.toSet().size)
    }

    @Test fun linesOfOneSplitPurchaseShowAsOneCount() {
        val lines = listOf(rows.single(), rows.single().copy(id = 2))
        val state = plannerState(todos, emptyList(), lines, listOf(Category(1, "[TEST] Fuel", TransactionType.EXPENSE)),
            emptyList(), false, day, mapOf(1L to 1L, 2L to 1L))
        assertEquals("1/5", state.progress(1)!!.figure())
    }

    private fun texts(state: PlannerState, quiet: Boolean): List<String> = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val widget = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) {
                val colors = schemes(context, Appearance())
                provideContent { WidgetTheme(colors) { PlannerBody(state, quiet, colors) } }
            }
        }
        val views = widget.compose(context, size = DpSize(250.dp, 220.dp)).apply(context, null)
        fun descendants(view: View): List<View> = if (view.visibility != View.VISIBLE) emptyList() else listOf(view) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
        descendants(views).filterIsInstance<TextView>().map { it.text.toString() }
    }

    @Test fun pinOrHiddenAmountsShowOnlyTheGenericPresentation() {
        assertEquals(listOf("Notifly", "Open app to view"), texts(state(hidden = true), quiet = true))
    }

    @Test fun headerCountsOpenToDos() {
        val shown = texts(state(hidden = false), quiet = false)
        assertTrue("Missions" in shown, shown.toString())
        assertTrue("2 open" in shown, shown.toString())
    }
}
