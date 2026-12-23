package ph.notifly.android.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.CheckboxDefaults
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import kotlin.time.Clock
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.Todo
import ph.notifly.domain.model.TodoKind
import ph.notifly.domain.model.TodoPeriod
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.TodoProgress
import ph.notifly.domain.model.windowOn
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.PlannerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.ui.PlannerState
import ph.notifly.ui.figure
import ph.notifly.ui.observePersonalSpending
import ph.notifly.ui.plannerState
import ph.notifly.ui.title
import ph.notifly.ui.todoLine

private data class PlannerData(val todos: List<Todo>, val rows: List<Transaction>, val categories: List<Category>,
                               val accounts: List<Account>, val look: Look)

/** One widget row: a period heading or a to-do under it. */
internal sealed interface PlannerWidgetRow {
    val id: Long
    data class Heading(val period: TodoPeriod, val done: Int, val total: Int) : PlannerWidgetRow { override val id = -1L - period.ordinal }
    data class Item(val progress: TodoProgress) : PlannerWidgetRow { override val id = progress.todo.id }
}

/** Today, then this week, then this month; open to-dos before done ones, and empty periods left out. */
internal fun plannerWidgetRows(state: PlannerState): List<PlannerWidgetRow> = TodoPeriod.entries.flatMap { period ->
    val rows = state.of(period)
    if (rows.isEmpty()) emptyList()
    else listOf(PlannerWidgetRow.Heading(period, rows.count { it.done }, rows.size)) + rows.map { PlannerWidgetRow.Item(it) }
}

class PlannerWidget : GlanceAppWidget(), KoinComponent {
    private val planner: PlannerRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val debts: DebtRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 110.dp), DpSize(250.dp, 110.dp), DpSize(250.dp, 220.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val today = today()
        val now = Clock.System.now()
        val todos = listOf(
            Todo(1, "Log cash spending", TodoPeriod.DAILY, startedOn = today, createdAt = now, doneFor = today),
            Todo(2, "Card promo: 5 fuel top-ups", TodoPeriod.MONTHLY, TodoKind.SPEND_COUNT, categoryId = 1, targetCount = 5,
                minEachMinor = 50_000, startedOn = today, createdAt = now),
            Todo(3, "Groceries for the month", TodoPeriod.MONTHLY, TodoKind.SPEND_TOTAL, categoryId = 2, targetMinor = 1_500_000,
                startedOn = today, createdAt = now),
        )
        fun spent(id: Long, minor: Long, category: Long) = Transaction(id = id, title = "Sample", amountMinor = minor, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "", categoryId = category, occurredAt = now, sourceApp = null, captureId = null, accountId = 1)
        val rows = listOf(spent(1, 60_000, 1), spent(2, 75_000, 1), spent(3, 820_000, 2))
        val categories = listOf(Category(1, "Fuel", TransactionType.EXPENSE), Category(2, "Groceries", TransactionType.EXPENSE))
        val state = plannerState(todos, emptyList(), rows, categories, emptyList(), hideAmounts = false, today = today, purchases = emptyMap())
        val schemes = schemes(context, Appearance())
        provideContent { WidgetTheme(schemes) { PlannerBody(state, quiet = false, schemes) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = combine(planner.observeTodos(), transactions.observePersonalSpending(debts), ledger.observeCategories(), ledger.observeAccounts(),
            looks(preferences), ::PlannerData)
            .combine(combine(transactions.observeMissionExclusions(), transactions.observePurchaseAnchors(), ::Pair), ::Pair)
        val seed = data.first()
        provideContent {
            val state by data.collectAsState(seed)
            val today by todayFlow().collectAsState(today())
            val schemes = schemes(LocalContext.current, state.first.look.appearance)
            val planner = plannerState(state.first.todos, emptyList(), state.first.rows, state.first.categories, state.first.accounts, state.first.look.quiet, today, state.second.second, exclusions = state.second.first)
            WidgetTheme(schemes) { PlannerBody(planner, state.first.look.quiet, schemes) }
        }
    }
}

/** Ticks or unticks a hand-checked to-do for its current period, straight from the widget. */
class ToggleTodoAction : ActionCallback, KoinComponent {
    private val planner: PlannerRepository by inject()

    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[TodoIdKey] ?: return
        val todo = planner.todo(id)?.takeIf { it.kind == TodoKind.CHECK } ?: return
        val start = todo.windowOn(today()).start
        planner.setDone(id, if (todo.doneFor == start) null else start)
    }

    companion object { val TodoIdKey = ActionParameters.Key<Long>("todo_id") }
}

@Composable
internal fun PlannerBody(state: PlannerState, quiet: Boolean, schemes: Schemes) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val wide = LocalSize.current.width >= 250.dp
    val rows = plannerWidgetRows(state)
    Frame(GlanceTheme.colors.primaryContainer, GlanceModifier.padding(start = 16.dp, end = 16.dp,
        top = if (context.resources.configuration.fontScale > 1.15f) 8.dp else 12.dp, bottom = 4.dp).clickable(open(context, "planner"))) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(GlanceModifier.width(0.dp).height(28.dp))
            Text(context.getString(R.string.widget_planner_label), style = style(16.sp, text, FontWeight.Medium), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
            val open = state.todos.count { !it.done }
            if (state.todos.isNotEmpty()) Text(if (open == 0) context.getString(R.string.widget_missions_all_done) else context.getString(R.string.widget_missions_open, open), style = style(13.sp, dim, FontWeight.Medium), maxLines = 1)
        }
        if (rows.isEmpty()) {
            Column(GlanceModifier.fillMaxSize().clickable(open(context, "planner")), verticalAlignment = Alignment.CenterVertically) {
                Text(context.getString(R.string.widget_missions_empty), style = style(14.sp, text, FontWeight.Medium), maxLines = 1)
                Text(context.getString(R.string.widget_missions_add), style = style(12.sp, dim), maxLines = 2)
            }
            return@Frame
        }
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(rows, itemId = { it.id }) { row ->
                when (row) {
                    is PlannerWidgetRow.Heading -> Row(GlanceModifier.fillMaxWidth().padding(top = if (LocalSize.current.height <= 110.dp) 0.dp else 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(row.period.title(), style = style(13.sp, text, FontWeight.Medium), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
                        Text(context.getString(R.string.widget_missions_count, row.done, row.total), style = style(12.sp, dim), maxLines = 1)
                    }
                    is PlannerWidgetRow.Item -> PlannerItem(row.progress, state, wide, schemes)
                }
            }
        }
    }
}

@Composable
private fun PlannerItem(p: TodoProgress, state: PlannerState, wide: Boolean, schemes: Schemes) {
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val largeText = context.resources.configuration.fontScale > 1.15f
    val compact = LocalSize.current.height <= 110.dp
    // End inset keeps figures clear of the list's scrollbar.
    if (p.todo.kind == TodoKind.CHECK) {
        // A tagged expense ticked it, so a tap opens the app instead of adding a hand tick that would outlive the tag.
        CheckBox(checked = p.done, onCheckedChange = if (p.doneByTag) open(context, "planner")
            else actionRunCallback<ToggleTodoAction>(actionParametersOf(ToggleTodoAction.TodoIdKey to p.todo.id)),
            text = p.todo.title + if (p.done) " · " + context.getString(R.string.widget_done) else "", style = style(14.sp, if (p.done) dim else text), maxLines = 1,
            colors = CheckboxDefaults.colors(checkedColor = GlanceTheme.colors.primary, uncheckedColor = GlanceTheme.colors.onPrimaryContainer),
            modifier = GlanceModifier.fillMaxWidth().height(48.dp).padding(end = 6.dp))
        return
    }
    val itemModifier = GlanceModifier.fillMaxWidth()
        .padding(top = if (compact) 8.dp else 12.dp, bottom = if (compact) 8.dp else 12.dp, end = 6.dp).clickable(open(context, "planner"))
    Column(itemModifier) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (compact) Spacer(GlanceModifier.width(0.dp).height(24.dp))
            Text(p.todo.title, style = style(14.sp, text), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
            Spacer(GlanceModifier.width(8.dp))
            if (compact || (wide && !largeText)) p.figure()?.let { Text(it, style = style(13.sp, text, FontWeight.Medium), maxLines = 1) }
        }
        if (!compact) {
            if (!wide || largeText) p.figure()?.let { Text(it, style = style(13.sp, text, FontWeight.Medium), maxLines = 1) }
            else Text(todoLine(p, state.categories, state.accounts, state.hideAmounts), style = style(12.sp, dim), maxLines = 1)
        }
        Spacer(GlanceModifier.height(4.dp))
        LinearProgressIndicator(p.fraction, GlanceModifier.fillMaxWidth().height(4.dp), color = GlanceTheme.colors.primary,
            backgroundColor = schemes.of(0.16f) { onPrimaryContainer })
    }
}

class PlannerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlannerWidget()
}
