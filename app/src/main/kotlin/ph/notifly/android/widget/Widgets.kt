package ph.notifly.android.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontFamily
import androidx.glance.text.FontStyle
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.util.Date
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.android.MainActivity
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.AccountBalance
import ph.notifly.ui.BudgetCadence
import ph.notifly.ui.BudgetWidgetConfig
import ph.notifly.ui.WidgetCapture
import ph.notifly.ui.WidgetDue
import ph.notifly.ui.accountBalances
import ph.notifly.ui.budgetLeft
import ph.notifly.ui.budgetSchedule
import ph.notifly.ui.capturesOn
import ph.notifly.ui.dueLabel
import ph.notifly.ui.duesWithin
import ph.notifly.ui.money
import ph.notifly.ui.periodLabel
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import ph.notifly.ui.theme.schemeFor

/** Amounts and merchant names stay off the home screen while App Lock is on or amounts are hidden. */
internal data class Look(val appearance: Appearance, val quiet: Boolean)

private const val MASKED = "₱ ••••"

internal fun looks(preferences: AppPreferences): Flow<Look> =
    combine(preferences.appearance, preferences.hideAmounts, preferences.pinSet) { appearance, hidden, pin -> Look(appearance, hidden || pin) }

private fun zone() = TimeZone.currentSystemDefault()

/** Read on every composition, so a refresh after midnight moves "today" even in a live session. */
internal fun today(): LocalDate = Clock.System.now().toLocalDateTime(zone()).date

/** Emits today's date, then again just after each midnight, so a session that stays open rolls over by itself. */
internal fun todayFlow(): Flow<LocalDate> = flow {
    while (true) {
        val day = today()
        emit(day)
        delay(day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone()).toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds() + 1_000)
    }
}

/** Light and dark schemes for the palette chosen in Look & feel; a forced mode uses one scheme for both. */
internal class Schemes(val light: ColorScheme, val dark: ColorScheme) {
    fun of(alpha: Float, role: ColorScheme.() -> Color): ColorProvider =
        ColorProvider(day = light.role().copy(alpha = alpha), night = dark.role().copy(alpha = alpha))
}

internal fun schemes(context: Context, appearance: Appearance): Schemes {
    fun scheme(dark: Boolean): ColorScheme = when {
        appearance.palette != NotiflyPalette.Wallpaper -> schemeFor(appearance.palette, dark)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> schemeFor(NotiflyPalette.Ube, dark)
    }
    return when (appearance.themeMode) {
        ThemeMode.LIGHT -> scheme(false).let { Schemes(it, it) }
        ThemeMode.DARK -> scheme(true).let { Schemes(it, it) }
        ThemeMode.SYSTEM -> Schemes(scheme(false), scheme(true))
    }
}

@Composable
internal fun WidgetTheme(schemes: Schemes, content: @Composable () -> Unit) =
    GlanceTheme(colors = ColorProviders(light = schemes.light, dark = schemes.dark), content = content)

internal fun open(context: Context, route: String): Action = actionStartActivity(
    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))

internal fun style(size: TextUnit, color: ColorProvider, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size, fontWeight = weight)

/** The surface every widget sits on: the launcher's corner radius on Android 12+, flat colour below. */
@Composable
internal fun Frame(color: ColorProvider, modifier: GlanceModifier = GlanceModifier, content: @Composable ColumnScope.() -> Unit) = Column(
    GlanceModifier.fillMaxSize().appWidgetBackground().background(color).then(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) GlanceModifier.cornerRadius(android.R.dimen.system_app_widget_background_radius)
        else GlanceModifier).then(modifier),
    content = content,
)

/** Pending is an open ring, confirmed a filled tick: the same pair as the app. */
@Composable
private fun StatusMark(confirmed: Boolean, size: Dp, tint: ColorProvider? = null) = Image(
    ImageProvider(if (confirmed) R.drawable.symbol_check_circle_filled else R.drawable.symbol_radio_button_unchecked),
    contentDescription = if (confirmed) "Confirmed" else "Needs review",
    modifier = GlanceModifier.size(size),
    colorFilter = ColorFilter.tint(tint ?: if (confirmed) GlanceTheme.colors.primary else GlanceTheme.colors.tertiary),
)

/** Pesos at full strength, centavos dimmer: the app's money treatment. */
@Composable
private fun Pesos(minor: Long, size: TextUnit, color: ColorProvider, cents: ColorProvider, quiet: Boolean) {
    if (quiet) { Text(MASKED, style = style(size, color, FontWeight.Medium)); return }
    val text = money(minor)
    val point = text.lastIndexOf('.')
    Row(verticalAlignment = Alignment.Bottom) {
        Text(text.take(point), style = style(size, color, FontWeight.Medium), maxLines = 1)
        Text(text.drop(point), style = style(size, cents, FontWeight.Medium), maxLines = 1)
    }
}

private fun Context.appLabel(packageName: String?): String? = packageName?.let {
    runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() }.getOrNull()
}

/** Re-renders every widget and re-arms the midnight refresh that rolls "today" over. */
suspend fun refreshWidgets(context: Context) {
    CapturesWidget().updateAll(context)
    BillsWidget().updateAll(context)
    BudgetWidget().updateAll(context)
    GoalWidget().updateAll(context)
    GoalsWidget().updateAll(context)
    PlannerWidget().updateAll(context)
    val midnight = today().plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone()).toEpochMilliseconds()
    context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, midnight, PendingIntent.getBroadcast(context, 0,
        Intent(context, WidgetClockReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
}

/**
 * Publishes the picker previews on Android 15+. An app update clears them and the platform rate-limits this call,
 * so it runs once per install; a rejected call is retried on the next process start.
 */
suspend fun publishWidgetPreviews(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
    val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    val published = context.getSharedPreferences("widget_previews", Context.MODE_PRIVATE)
    if (published.getLong("installed", -1) == installed) return
    val manager = GlanceAppWidgetManager(context)
    val results = listOf(CapturesWidgetReceiver::class, BillsWidgetReceiver::class, BudgetWidgetReceiver::class, GoalWidgetReceiver::class, GoalsWidgetReceiver::class,
        PlannerWidgetReceiver::class)
        .map { runCatching { manager.setWidgetPreviews(it) }.getOrNull() }
    if (results.all { it == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }) published.edit().putLong("installed", installed).apply()
}

/** Midnight, a clock change or a time-zone change: dates on every widget may have moved. */
class WidgetClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Our own midnight alarm carries no action. A reboot clears it, so boot re-arms it.
        val known = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED)
        if (intent.action != null && intent.action !in known) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { refreshWidgets(context.applicationContext) } finally { pending.finish() }
        }
    }
}

@Composable
internal fun PrivateWidget() {
    val context = LocalContext.current
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(12.dp).clickable(open(context, "home"))) {
        Text("Notifly", style = style(14.sp, GlanceTheme.colors.onSurface, FontWeight.Medium))
        Text("Open app to view", style = style(12.sp, GlanceTheme.colors.onSurfaceVariant))
    }
}

// ---------------------------------------------------------------- Today's captures

private data class CapturesData(val rows: List<Transaction>, val drafts: List<CapturedDraft>, val look: Look)

class CapturesWidget : GlanceAppWidget(), KoinComponent {
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 110.dp), DpSize(250.dp, 110.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { WidgetTheme(schemes(context, Appearance())) { Captures(PreviewData.captures(), quiet = false) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = combine(transactions.observeAll(), ledger.observeDrafts(), looks(preferences), ::CapturesData)
        val seed = data.first()
        provideContent {
            val state by data.collectAsState(seed)
            val schemes = schemes(LocalContext.current, state.look.appearance)
            val today by todayFlow().collectAsState(today())
            WidgetTheme(schemes) { Captures(capturesOn(state.rows, state.drafts, today, zone()), state.look.quiet) }
        }
    }
}

@Composable
private fun Captures(all: List<WidgetCapture>, quiet: Boolean) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 250.dp
    val pending = all.count { !it.confirmed }
    val muted = GlanceTheme.colors.onSurfaceVariant
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Row(GlanceModifier.fillMaxWidth().height(32.dp).clickable(open(context, if (pending > 0) "transactions?filter=review" else "transactions")),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Today", style = style(16.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), modifier = GlanceModifier.defaultWeight())
            if (all.isNotEmpty()) {
                StatusMark(confirmed = pending == 0, size = 16.dp)
                Spacer(GlanceModifier.width(6.dp))
                Text(when {
                    pending > 0 -> "$pending to review"
                    wide -> "Every ping, checked"
                    else -> "All checked"
                }, style = style(13.sp, if (pending > 0) GlanceTheme.colors.tertiary else muted, FontWeight.Medium))
            }
        }
        if (all.isEmpty()) {
            Column(GlanceModifier.fillMaxSize().clickable(open(context, "home")), verticalAlignment = Alignment.CenterVertically) {
                Text("Quiet so far today.", style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp,
                    fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic))
                Text("Pings from your allowed apps land here.", style = style(12.sp, muted))
            }
            return@Frame
        }
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(all.take(5), itemId = { it.route.hashCode().toLong() }) { row ->
                val label = context.appLabel(row.sourceApp)
                val time = DateFormat.getTimeFormat(context).format(Date(row.at.toEpochMilliseconds()))
                val amountColor = when (row.type) {
                    TransactionType.INCOME -> GlanceTheme.colors.primary
                    TransactionType.EXPENSE -> GlanceTheme.colors.onSurface
                    TransactionType.TRANSFER -> muted
                }
                val sign = when (row.type) { TransactionType.INCOME -> "+"; TransactionType.EXPENSE -> "−"; TransactionType.TRANSFER -> "" }
                // End inset keeps amounts clear of the list's scrollbar.
                Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 6.dp).clickable(open(context, row.route)),
                    verticalAlignment = Alignment.CenterVertically) {
                    StatusMark(row.confirmed, 20.dp)
                    Spacer(GlanceModifier.width(12.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(if (quiet) label ?: when (row.type) { TransactionType.INCOME -> "Money in"; TransactionType.EXPENSE -> "Payment"; TransactionType.TRANSFER -> "Transfer" } else row.title, style = style(14.sp, GlanceTheme.colors.onSurface), maxLines = 1)
                        if (wide) Text(listOfNotNull(label.takeIf { !quiet }, time).joinToString(" · "), style = style(12.sp, muted), maxLines = 1)
                    }
                    Spacer(GlanceModifier.width(8.dp))
                    Text(if (quiet) MASKED else sign + money(row.amountMinor), style = style(14.sp, amountColor, FontWeight.Medium), maxLines = 1)
                }
            }
        }
    }
}

class CapturesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CapturesWidget()
}

// ---------------------------------------------------------------- Upcoming bills

private data class BillsData(val bills: List<Bill>, val debts: List<DebtStatus>, val balances: List<AccountBalance>, val look: Look)

class BillsWidget : GlanceAppWidget(), KoinComponent {
    private val bills: BillRepository by inject()
    private val debts: DebtRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(180.dp, 40.dp), DpSize(110.dp, 110.dp), DpSize(180.dp, 110.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { WidgetTheme(schemes(context, Appearance())) { Bills(PreviewData.dues(today()), today(), quiet = false) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ledgerState = combine(debts.observeDebts(), debts.observePayments(), transactions.observeAll(), ledger.observeAccounts()) {
            debtList, payments, rows, accounts: List<Account> -> debtStatuses(debtList, payments, rows, today()) to accountBalances(accounts, rows)
        }
        val data = combine(bills.observeBills(), ledgerState, looks(preferences)) { billList, (statuses, balances), look ->
            BillsData(billList, statuses, balances, look)
        }
        val seed = data.first()
        provideContent {
            val state by data.collectAsState(seed)
            val today by todayFlow().collectAsState(today())
            WidgetTheme(schemes(LocalContext.current, state.look.appearance)) {
                Bills(duesWithin(state.bills, state.debts, state.balances, today), today, state.look.quiet)
            }
        }
    }
}

@Composable
private fun dueColor(due: WidgetDue, today: LocalDate): ColorProvider = when {
    due.dueOn < today -> GlanceTheme.colors.error
    due.dueOn.toEpochDays() - today.toEpochDays() <= 1 -> GlanceTheme.colors.tertiary
    else -> GlanceTheme.colors.onSurfaceVariant
}

@Composable
private fun Bills(dues: List<WidgetDue>, today: LocalDate, quiet: Boolean) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val size = LocalSize.current
    val muted = GlanceTheme.colors.onSurfaceVariant
    val showAmount = size.width >= 180.dp
    @Composable fun Amount(due: WidgetDue) = Column(horizontalAlignment = Alignment.End) {
        Text(if (quiet) MASKED else money(due.amountMinor), style = style(14.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), maxLines = 1)
        if (due.owed) Text("owed", style = style(11.sp, muted))
    }
    if (size.height < 110.dp) {
        val first = dues.firstOrNull()
        Frame(GlanceTheme.colors.surface, GlanceModifier.padding(horizontal = 16.dp, vertical = 8.dp)
            .clickable(open(context, if (dues.size == 1) first!!.route else "bills"))) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    if (first == null) {
                        Text("Nothing due soon", style = style(14.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), maxLines = 1)
                        Text("Next 5 days are clear", style = style(12.sp, muted), maxLines = 1)
                    } else {
                        Text(first.name, style = style(15.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), maxLines = 1)
                        Row {
                            Text(dueLabel(first.dueOn, today), style = style(12.sp, dueColor(first, today), FontWeight.Medium), maxLines = 1)
                            if (dues.size > 1) Text(" · +${dues.size - 1}" + if (showAmount) " more" else "", style = style(12.sp, muted), maxLines = 1)
                        }
                    }
                }
                if (first != null && showAmount) { Spacer(GlanceModifier.width(8.dp)); Amount(first) }
            }
        }
        return
    }
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Row(GlanceModifier.fillMaxWidth().height(32.dp).clickable(open(context, "bills")), verticalAlignment = Alignment.CenterVertically) {
            Text("Due soon", style = style(16.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), modifier = GlanceModifier.defaultWeight())
            Text("Next 5 days", style = style(12.sp, muted))
        }
        if (dues.isEmpty()) {
            Column(GlanceModifier.fillMaxSize().clickable(open(context, "bills")), verticalAlignment = Alignment.CenterVertically) {
                Text("Nothing due.", style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp,
                    fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic))
                Text("Bills, installments and card dues show here 5 days ahead.", style = style(12.sp, muted))
            }
            return@Frame
        }
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(dues, itemId = { "${it.route}|${it.name}|${it.dueOn}".hashCode().toLong() }) { due ->
                Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 6.dp).clickable(open(context, due.route)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight()) {
                        Text(due.name, style = style(14.sp, GlanceTheme.colors.onSurface), maxLines = 1)
                        Text(dueLabel(due.dueOn, today), style = style(12.sp, dueColor(due, today), FontWeight.Medium), maxLines = 1)
                    }
                    if (showAmount) { Spacer(GlanceModifier.width(8.dp)); Amount(due) }
                }
            }
        }
    }
}

class BillsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BillsWidget()
}

// ---------------------------------------------------------------- Remaining budget

internal val BudgetCadenceKey = stringPreferencesKey("budget_cadence")
internal val BudgetAnchorKey = longPreferencesKey("budget_anchor")
internal val BudgetLimitKey = longPreferencesKey("budget_limit")

internal fun Preferences.budgetConfig(): BudgetWidgetConfig? {
    val cadence = BudgetCadence.entries.firstOrNull { it.name == this[BudgetCadenceKey] } ?: return null
    val anchor = this[BudgetAnchorKey] ?: return null
    val limit = this[BudgetLimitKey]?.takeIf { it > 0 } ?: return null
    return BudgetWidgetConfig(cadence, LocalDate.fromEpochDays(anchor), limit)
}

private data class BudgetData(val rows: List<Transaction>, val drafts: List<CapturedDraft>, val paySchedule: PaySchedule?, val look: Look)

class BudgetWidget : GlanceAppWidget(), KoinComponent {
    override val stateDefinition: androidx.glance.state.GlanceStateDefinition<Preferences> = EncryptedWidgetState
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(180.dp, 40.dp), DpSize(250.dp, 40.dp),
        DpSize(110.dp, 110.dp), DpSize(250.dp, 110.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val schemes = schemes(context, Appearance())
        val today = today()
        val data = BudgetData(PreviewData.budgetRows(today), emptyList(), null, Look(Appearance(), quiet = false))
        val config = BudgetWidgetConfig(BudgetCadence.MONTHLY, LocalDate(today.year, today.month, 1), 15_000_00)
        provideContent { WidgetTheme(schemes) { Budget(config, data, today, schemes, open(context, "insights")) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = combine(transactions.observeAll(), ledger.observeDrafts(), preferences.paySchedule, looks(preferences), ::BudgetData)
        val seed = data.first()
        val setup = Intent(context, BudgetWidgetSetupActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, GlanceAppWidgetManager(context).getAppWidgetId(id))
        provideContent {
            val state by data.collectAsState(seed)
            val schemes = schemes(LocalContext.current, state.look.appearance)
            val today by todayFlow().collectAsState(today())
            WidgetTheme(schemes) { Budget(currentState<Preferences>().budgetConfig(), state, today, schemes, actionStartActivity(setup)) }
        }
    }
}

@Composable
private fun Budget(config: BudgetWidgetConfig?, data: BudgetData, today: LocalDate, schemes: Schemes, setup: Action) {
    if (data.look.quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = schemes.of(0.72f) { onPrimaryContainer }
    val quiet = data.look.quiet
    val size = LocalSize.current
    val compact = size.height < 110.dp
    val wide = size.width >= 250.dp
    val pad = if (compact) GlanceModifier.padding(horizontal = 16.dp, vertical = 10.dp) else GlanceModifier.padding(horizontal = 16.dp, vertical = 14.dp)
    val lostSchedule = config?.cadence == BudgetCadence.PAY_SCHEDULE && data.paySchedule == null
    if (config == null || lostSchedule) {
        Frame(GlanceTheme.colors.primaryContainer, pad.clickable(setup)) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Text("Remaining budget", style = style(14.sp, text, FontWeight.Medium), maxLines = 1)
                Text(if (lostSchedule) "Pay schedule removed · tap to fix" else "Tap to set it up", style = style(12.sp, dim), maxLines = 1)
            }
        }
        return
    }
    val left = budgetLeft(data.rows, data.drafts, budgetSchedule(config.cadence, config.anchor, data.paySchedule), config.limitMinor, today, zone())
    val over = left.leftMinor < 0
    val days = if (left.daysLeft == 1) "last day" else "${left.daysLeft} days to go"
    val progress = (left.spentMinor.toFloat() / left.limitMinor).coerceIn(0f, 1f)
    @Composable fun Bar() = LinearProgressIndicator(progress, GlanceModifier.fillMaxWidth().height(4.dp),
        color = if (over) GlanceTheme.colors.error else GlanceTheme.colors.primary, backgroundColor = schemes.of(0.16f) { onPrimaryContainer })
    /** Per-day allowance and the pending line: under the bar when tall, beside it at 4x1. */
    @Composable fun Details() {
        if (!quiet && !over) Text("${money(left.perDayMinor)} a day", style = style(12.sp, text, FontWeight.Medium), maxLines = 1)
        if (left.pendingMinor > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            StatusMark(false, 14.dp, tint = text)
            Spacer(GlanceModifier.width(6.dp))
            Text(if (quiet) "Pending hidden" else "${money(left.pendingMinor)} pending", style = style(12.sp, dim), maxLines = 1)
        }
    }
    @Composable fun Summary(modifier: GlanceModifier) = Column(modifier) {
        Pesos(if (over) -left.leftMinor else left.leftMinor, if (wide && !compact) 28.sp else if (size.width >= 180.dp) 22.sp else 20.sp, text, dim, quiet)
        Text(if (over) "over · $days" else "left · $days", style = style(12.sp, dim), maxLines = 1)
        Spacer(GlanceModifier.height(6.dp))
        Bar()
    }
    Frame(GlanceTheme.colors.primaryContainer, pad.clickable(open(context, "insights"))) {
        if (compact && wide) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Summary(GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(16.dp))
                Column(GlanceModifier.defaultWeight()) { Details() }
            }
            return@Frame
        }
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                // Narrow widgets drop "This fortnight ·" so the dates survive.
                val label = periodLabel(config.cadence, left.period)
                Text(if (wide) label else label.substringAfter(" · "), style = style(12.sp, dim), maxLines = 1)
                Spacer(GlanceModifier.height(2.dp))
            }
            Summary(GlanceModifier.fillMaxWidth())
            if (!compact) {
                Spacer(GlanceModifier.height(8.dp))
                Details()
            }
        }
    }
}

class BudgetWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BudgetWidget()
}

// ---------------------------------------------------------------- Picker previews

/** Made-up rows for the launcher's widget picker; never real data. Captures shows two rows: a third clips in the 4x2 picker card. */
private object PreviewData {
    fun captures(): List<WidgetCapture> {
        val now = Clock.System.now()
        return listOf(
            WidgetCapture("Coffee", null, 185_00, TransactionType.EXPENSE, confirmed = false, now - 12.minutes, "transactions"),
            WidgetCapture("Groceries", null, 1_242_50, TransactionType.EXPENSE, confirmed = true, now - 95.minutes, "transactions"),
        )
    }

    fun dues(today: LocalDate): List<WidgetDue> = listOf(
        WidgetDue("Electricity", today, 2_340_00, "bills"),
        WidgetDue("Internet", today.plus(2, DateTimeUnit.DAY), 1_699_00, "bills"),
        WidgetDue("Card payment", today.plus(4, DateTimeUnit.DAY), 8_500_00, "bills"),
    )

    fun budgetRows(today: LocalDate): List<Transaction> {
        fun row(title: String, minor: Long, status: TransactionStatus) = Transaction(title = title, amountMinor = minor,
            type = TransactionType.EXPENSE, status = status, category = "Other",
            occurredAt = LocalDate(today.year, today.month, 1).atStartOfDayIn(zone()), // inside the budget period; the widget reads no ids
            sourceApp = null, captureId = null, accountId = 0)
        return listOf(row("Groceries", 4_250_00, TransactionStatus.CONFIRMED), row("Transport", 2_100_00, TransactionStatus.CONFIRMED),
            row("Coffee", 185_00, TransactionStatus.NEEDS_REVIEW))
    }
}
