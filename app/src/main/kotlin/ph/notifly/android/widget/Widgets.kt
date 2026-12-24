package ph.notifly.android.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.graphics.Typeface
import android.text.TextPaint
import android.text.format.DateFormat
import android.util.TypedValue
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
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
import kotlinx.coroutines.flow.flowOn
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
import ph.notifly.android.service.createNotificationChannels
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.satSub
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.inCurrency
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.currentStatements
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.CardStatementRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.AccountBalance
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.ui.BudgetLeft
import ph.notifly.ui.BudgetProgress
import ph.notifly.ui.BudgetWidgetConfig
import ph.notifly.ui.budgetProgress
import ph.notifly.ui.WidgetCapture
import ph.notifly.ui.WidgetDue
import ph.notifly.ui.accountBalances
import ph.notifly.ui.observePersonalSpending
import ph.notifly.ui.budgetLeft
import ph.notifly.domain.model.budgetSchedule
import ph.notifly.ui.capturesOn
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

/** The surface every widget sits on: the launcher's corner radius on Android 12+, flat color below. */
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
    contentDescription = LocalContext.current.getString(if (confirmed) R.string.widget_confirmed else R.string.widget_needs_review),
    modifier = GlanceModifier.size(size),
    colorFilter = ColorFilter.tint(tint ?: if (confirmed) GlanceTheme.colors.primary else GlanceTheme.colors.tertiary),
)

/** Fit the exact amount before dropping detail; never clip away its centavos. */
@Composable
private fun Pesos(minor: Long, size: TextUnit, color: ColorProvider, widthDp: Float, suffix: String = "", prefix: String = "") {
    val context = LocalContext.current
    val metrics = context.resources.displayMetrics
    val label = prefix + money(minor) + suffix
    val paint = TextPaint().apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    var sp = size.value
    fun fits(): Boolean {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics)
        return paint.measureText(label) <= widthDp * metrics.density
    }
    while (!fits() && sp > 12f) sp -= 1f
    Text(if (fits()) label else context.getString(R.string.widget_open_app), style = style(sp.sp, color, FontWeight.Medium), maxLines = 1)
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

/** Midnight, a clock, time-zone or language change: the text on every widget may be stale. */
class WidgetClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Our own midnight alarm carries no action. A reboot clears it, so boot re-arms it.
        val known = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCALE_CHANGED)
        if (intent.action != null && intent.action !in known) return
        if (intent.action == Intent.ACTION_LOCALE_CHANGED) createNotificationChannels(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { refreshWidgets(context.applicationContext) } finally { pending.finish() }
        }
    }
}

@Composable
internal fun PrivateWidget() {
    val context = LocalContext.current
    val strip = LocalSize.current.height < 64.dp ||
        (context.resources.configuration.fontScale > 1.15f && LocalSize.current.height < 110.dp)
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(horizontal = 16.dp, vertical = if (strip) 4.dp else 12.dp)
        .clickable(open(context, "home"))) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (strip) Text(context.getString(R.string.widget_private_strip), style = style(12.sp, GlanceTheme.colors.onSurface), maxLines = 1)
            else {
                Text(context.getString(R.string.app_name), style = style(16.sp, GlanceTheme.colors.onSurface, FontWeight.Medium))
                Text(context.getString(R.string.widget_private_text), style = style(12.sp, GlanceTheme.colors.onSurfaceVariant))
            }
        }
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
internal fun Captures(all: List<WidgetCapture>, quiet: Boolean) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 250.dp
    val stacked = !wide || context.resources.configuration.fontScale > 1.15f
    val metadata = wide
    val pending = all.count { !it.confirmed }
    val muted = GlanceTheme.colors.onSurfaceVariant
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(start = 16.dp, end = 16.dp,
        top = if (context.resources.configuration.fontScale > 1.15f) 8.dp else 12.dp, bottom = 4.dp)
        .clickable(open(context, if (pending > 0) "transactions?filter=review" else "transactions"))) {
        Row(GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically) {
            Spacer(GlanceModifier.width(0.dp).height(28.dp))
            Text(context.getString(R.string.widget_today), style = style(if (wide) 16.sp else 14.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
            if (all.isNotEmpty()) {
                if (wide) {
                    StatusMark(confirmed = pending == 0, size = 16.dp)
                    Spacer(GlanceModifier.width(6.dp))
                }
                Text(when {
                    pending > 0 -> context.getString(R.string.widget_to_review, pending)
                    wide && !stacked -> context.getString(R.string.widget_every_ping)
                    else -> context.getString(R.string.widget_all_checked)
                }, style = style(if (wide) 13.sp else 12.sp, if (pending > 0) GlanceTheme.colors.tertiary else muted, FontWeight.Medium), maxLines = 1)
            }
        }
        if (all.isEmpty()) {
            Column(GlanceModifier.fillMaxSize().clickable(open(context, "home")), verticalAlignment = Alignment.CenterVertically) {
                Text(context.getString(R.string.widget_quiet_title), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp,
                    fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic))
                Text(context.getString(R.string.widget_quiet_body), style = style(12.sp, muted))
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
                Row(GlanceModifier.fillMaxWidth().padding(end = 6.dp).clickable(open(context, row.route)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(GlanceModifier.width(0.dp).height(if (stacked && metadata) 72.dp else if (stacked) 64.dp else 56.dp))
                    StatusMark(row.confirmed, 20.dp)
                    Spacer(GlanceModifier.width(12.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(if (quiet) label ?: when (row.type) { TransactionType.INCOME -> context.getString(R.string.widget_money_in); TransactionType.EXPENSE -> context.getString(R.string.widget_payment); TransactionType.TRANSFER -> context.getString(R.string.widget_transfer) } else row.title, style = style(14.sp, GlanceTheme.colors.onSurface), maxLines = 1)
                        if (metadata) Text(listOfNotNull(label, time).joinToString(" · "), style = style(12.sp, muted), maxLines = 1)
                        if (stacked) Pesos(row.amountMinor, 14.sp, amountColor, LocalSize.current.width.value - 70f, prefix = sign)
                    }
                    if (!stacked) {
                        Spacer(GlanceModifier.width(8.dp))
                        Text(sign + money(row.amountMinor), style = style(14.sp, amountColor, FontWeight.Medium), maxLines = 1)
                    }
                }
            }
        }
    }
}

class CapturesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CapturesWidget()
}

// ---------------------------------------------------------------- Upcoming bills

private data class BillsData(val bills: List<Bill>, val debts: List<DebtStatus>, val balances: List<AccountBalance>, val statements: List<CardStatement>, val rows: List<Transaction>, val look: Look)

class BillsWidget : GlanceAppWidget(), KoinComponent {
    private val bills: BillRepository by inject()
    private val cardStatements: CardStatementRepository by inject()
    private val debts: DebtRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(180.dp, 40.dp),
        DpSize(110.dp, 64.dp), DpSize(180.dp, 64.dp), DpSize(250.dp, 64.dp), DpSize(110.dp, 110.dp), DpSize(180.dp, 110.dp), DpSize(250.dp, 110.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { WidgetTheme(schemes(context, Appearance())) { Bills(PreviewData.dues(today()), today(), quiet = false) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ledgerState = combine(debts.observeDebts(), debts.observePayments(), transactions.observeAll(), ledger.observeAccounts(), cardStatements.observeStatements()) {
            debtList, payments, rows, accounts: List<Account>, statementList ->
            Triple(debtStatuses(debtList, payments, rows, today()), accountBalances(accounts, rows), statementList to rows)
        }
        val data = combine(bills.observeBills(), ledgerState, looks(preferences)) { billList, (statuses, balances, statementInputs), look ->
            BillsData(billList, statuses, balances, statementInputs.first, statementInputs.second, look)
        }
        val seed = data.first()
        provideContent {
            val state by data.collectAsState(seed)
            val today by todayFlow().collectAsState(today())
            val current = remember(state, today) { currentStatements(state.balances.map { it.account }, state.statements, state.rows, today, zone()) }
            WidgetTheme(schemes(LocalContext.current, state.look.appearance)) {
                Bills(duesWithin(state.bills, state.debts, state.balances, today, statements = current), today, state.look.quiet)
            }
        }
    }
}

internal fun dueText(context: Context, dueOn: LocalDate, today: LocalDate): String =
    when (val days = (dueOn.toEpochDays() - today.toEpochDays()).toInt()) {
        0 -> context.getString(R.string.widget_due_today)
        1 -> context.getString(R.string.widget_due_tomorrow)
        else -> if (days < 0) context.resources.getQuantityString(R.plurals.widget_overdue, -days, -days)
            else context.getString(R.string.widget_due_days, days)
    }

@Composable
private fun dueColor(due: WidgetDue, today: LocalDate): ColorProvider = when {
    due.dueOn < today -> GlanceTheme.colors.error
    due.dueOn.toEpochDays() - today.toEpochDays() <= 1 -> GlanceTheme.colors.tertiary
    else -> GlanceTheme.colors.onSurfaceVariant
}

@Composable
internal fun Bills(dues: List<WidgetDue>, today: LocalDate, quiet: Boolean) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val size = LocalSize.current
    val muted = GlanceTheme.colors.onSurfaceVariant
    val showAmount = size.width >= 180.dp
    val stacked = size.width < 250.dp || context.resources.configuration.fontScale > 1.15f
    @Composable fun Amount(due: WidgetDue) = Column(horizontalAlignment = Alignment.End) {
        Pesos(due.amountMinor, 14.sp, GlanceTheme.colors.onSurface, (size.width.value - 32f) * 0.45f)
    }
    if (size.height < 110.dp) {
        val first = dues.firstOrNull()
        val oneLine = size.height < 64.dp || context.resources.configuration.fontScale > 1.15f
        // The strip centers its one line; padding would clip it at the largest font sizes.
        Frame(GlanceTheme.colors.surface, GlanceModifier.padding(horizontal = 16.dp, vertical = if (size.height < 64.dp) 0.dp else 8.dp)
            .clickable(open(context, if (dues.size == 1) first!!.route else "bills"))) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    if (first == null) {
                        Text(context.getString(R.string.widget_nothing_due_soon), style = style(14.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), maxLines = 1)
                        if (!oneLine) Text(context.getString(R.string.widget_next_days_clear), style = style(12.sp, muted), maxLines = 1)
                    } else if (oneLine) {
                        Text("${dueText(context, first.dueOn, today)} · ${first.name}" + if (dues.size > 1) " · +${dues.size - 1}" else "",
                            style = style(12.sp, dueColor(first, today), FontWeight.Medium), maxLines = 1)
                    } else {
                        Text(first.name, style = style(15.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), maxLines = 1)
                        Row {
                            Text(dueText(context, first.dueOn, today) + if (first.owed) " · " + context.getString(R.string.widget_owed) else "", style = style(12.sp, dueColor(first, today), FontWeight.Medium), maxLines = 1)
                            if (dues.size > 1) Text(" · +${dues.size - 1}" + if (showAmount) " " + context.getString(R.string.widget_more) else "", style = style(12.sp, muted), maxLines = 1)
                        }
                    }
                }
                if (!oneLine && first != null && showAmount && !stacked) { Spacer(GlanceModifier.width(8.dp)); Amount(first) }
            }
        }
        return
    }
    Frame(GlanceTheme.colors.surface, GlanceModifier.padding(start = 16.dp, end = 16.dp,
        top = if (context.resources.configuration.fontScale > 1.15f) 8.dp else 12.dp, bottom = 4.dp).clickable(open(context, "bills"))) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(GlanceModifier.width(0.dp).height(28.dp))
            Text(context.getString(R.string.widget_due_soon), style = style(if (size.width < 180.dp) 14.sp else 16.sp, GlanceTheme.colors.onSurface, FontWeight.Medium), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
            if (size.width >= 250.dp) Text(context.getString(R.string.widget_next_days), style = style(12.sp, muted))
        }
        if (dues.isEmpty()) {
            Column(GlanceModifier.fillMaxSize().clickable(open(context, "bills")), verticalAlignment = Alignment.CenterVertically) {
                Text(context.getString(R.string.widget_nothing_due), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp,
                    fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic))
                Text(context.getString(R.string.widget_bills_empty), style = style(12.sp, muted))
            }
            return@Frame
        }
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(dues, itemId = { "${it.route}|${it.name}|${it.dueOn}".hashCode().toLong() }) { due ->
                Row(GlanceModifier.fillMaxWidth().padding(end = 6.dp).clickable(open(context, due.route)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(GlanceModifier.width(0.dp).height(if (stacked) 72.dp else 56.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(due.name, style = style(14.sp, GlanceTheme.colors.onSurface), maxLines = 1)
                        Text(dueText(context, due.dueOn, today) + if (due.owed) " · " + context.getString(R.string.widget_owed) else "", style = style(12.sp, dueColor(due, today), FontWeight.Medium), maxLines = 1)
                        if (stacked && showAmount) Pesos(due.amountMinor, 14.sp, GlanceTheme.colors.onSurface, size.width.value - 38f)
                    }
                    if (showAmount && !stacked) { Spacer(GlanceModifier.width(8.dp)); Amount(due) }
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

internal val BudgetFollowKey = booleanPreferencesKey("budget_follow")

internal fun Preferences.budgetConfig(): BudgetWidgetConfig? {
    if (this[BudgetFollowKey] == true) return BudgetWidgetConfig(BudgetCadence.MONTHLY, LocalDate(2024, 1, 1), 0, followBudgets = true)
    val cadence = BudgetCadence.entries.firstOrNull { it.name == this[BudgetCadenceKey] } ?: return null
    val anchor = this[BudgetAnchorKey] ?: return null
    val limit = this[BudgetLimitKey]?.takeIf { it > 0 } ?: return null
    return BudgetWidgetConfig(cadence, LocalDate.fromEpochDays(anchor), limit)
}

internal data class BudgetData(val rows: List<Transaction>, val drafts: List<CapturedDraft>, val paySchedule: PaySchedule?, val look: Look,
    val progress: BudgetProgress? = null)

class BudgetWidget : GlanceAppWidget(), KoinComponent {
    override val stateDefinition: androidx.glance.state.GlanceStateDefinition<Preferences> = EncryptedWidgetState
    private val transactions: TransactionRepository by inject()
    private val debts: DebtRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(180.dp, 40.dp), DpSize(250.dp, 40.dp),
        DpSize(110.dp, 64.dp), DpSize(180.dp, 64.dp), DpSize(250.dp, 64.dp),
        DpSize(110.dp, 110.dp), DpSize(250.dp, 110.dp), DpSize(250.dp, 170.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val schemes = schemes(context, Appearance())
        val today = today()
        val data = BudgetData(PreviewData.budgetRows(today), emptyList(), null, Look(Appearance(), quiet = false))
        val config = BudgetWidgetConfig(BudgetCadence.MONTHLY, LocalDate(today.year, today.month, 1), 15_000_00)
        provideContent { WidgetTheme(schemes) { Budget(config, data, today, schemes, open(context, "insights")) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val base = combine(transactions.observePersonalSpending(debts), ledger.observeDrafts(), preferences.paySchedule, looks(preferences), ::BudgetData)
        // Reuses base's rows so the widget subscribes to spending once.
        val data = combine(base, ledger.observeCategories(), ledger.observeBudgetGroups(), ledger.observeFinancialConfiguration(),
            combine(debts.observeDebts(), todayFlow(), ::Pair)) { b, categories, groups, config, (owed, today) ->
            val disbursements = owed.mapNotNull { it.disbursementTransactionId }.toSet()
            val spendable = b.rows.filter { it.status == TransactionStatus.NEEDS_REVIEW || it.id !in disbursements }
            b.copy(progress = budgetProgress(spendable, categories, groups, config, b.paySchedule, today, zone()))
        }.flowOn(Dispatchers.Default)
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
internal fun Budget(config: BudgetWidgetConfig?, data: BudgetData, today: LocalDate, schemes: Schemes, setup: Action) {
    if (data.look.quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val quiet = data.look.quiet
    val size = LocalSize.current
    val compact = size.height < 110.dp
    val wide = size.width >= 250.dp
    val largeText = context.resources.configuration.fontScale > 1.15f
    val oneLine = size.height < 64.dp || (compact && largeText)
    val pad = GlanceModifier.padding(horizontal = 16.dp, vertical = if (oneLine) 4.dp else if (compact) 8.dp else if (size.height < 170.dp) 12.dp else 16.dp)
    val follow = config?.followBudgets == true
    val lostSchedule = !follow && config?.cadence == BudgetCadence.PAY_SCHEDULE && data.paySchedule == null
    val left = when {
        config == null || lostSchedule -> null
        follow -> data.progress?.let { p ->
            p.cap?.let { cap ->
                val zone = zone()
                fun LocalDate.inPeriod() = this >= p.period.start && this < p.period.next
                val pending = data.rows.inCurrency().filter { it.status == TransactionStatus.NEEDS_REVIEW && it.type == TransactionType.EXPENSE &&
                    it.occurredAt.toLocalDateTime(zone).date.inPeriod() }.sumOf { it.amountMinor } +
                    data.drafts.filter { it.type == TransactionType.EXPENSE && it.occurredAt.toLocalDateTime(zone).date.inPeriod() }.sumOf { it.amountMinor }
                BudgetLeft(p.period, cap.effectiveMinor, cap.spentMinor, pending, today)
            }
        }
        else -> budgetLeft(data.rows, data.drafts, budgetSchedule(config.cadence, config.anchor, data.paySchedule), config.limitMinor, today, zone())
    }
    if (config == null || left == null) {
        Frame(GlanceTheme.colors.primaryContainer, pad.clickable(if (follow) open(context, "budgets") else setup)) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (!oneLine) Text(context.getString(R.string.widget_budget_label), style = style(16.sp, text, FontWeight.Medium), maxLines = 1)
                Text(context.getString(if (follow) R.string.widget_budget_set_overall else if (lostSchedule) R.string.widget_budget_schedule_removed else R.string.widget_tap_setup),
                    style = style(12.sp, dim), maxLines = 1)
            }
        }
        return
    }
    val over = left.leftMinor < 0
    val days = if (left.daysLeft == 1) context.getString(R.string.widget_last_day) else context.getString(R.string.widget_days_to_go, left.daysLeft)
    val progress = if (left.limitMinor <= 0) 1f else (left.spentMinor.toFloat() / left.limitMinor).coerceIn(0f, 1f)
    @Composable fun Bar() = LinearProgressIndicator(progress, GlanceModifier.fillMaxWidth().height(4.dp),
        color = if (over) GlanceTheme.colors.tertiary else GlanceTheme.colors.primary, backgroundColor = schemes.of(0.16f) { onPrimaryContainer })
    /** Pending never changes the remaining figure and stays on its own line. */
    @Composable fun Details() {
        if (!quiet && !over) Text(context.getString(R.string.widget_per_day, money(left.perDayMinor)), style = style(12.sp, text, FontWeight.Medium), maxLines = 1)
        if (left.pendingMinor > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            StatusMark(false, 14.dp, tint = text)
            Spacer(GlanceModifier.width(6.dp))
            Text(if (quiet) context.getString(R.string.widget_pending_hidden) else context.getString(R.string.widget_amount_pending, money(left.pendingMinor)), style = style(12.sp, dim), maxLines = 1)
        }
    }
    @Composable fun Summary(modifier: GlanceModifier) = Column(modifier) {
        Pesos(if (over) satSub(left.spentMinor, left.limitMinor) else left.leftMinor,
            if (size.height < 170.dp && largeText) 20.sp else if (wide) 28.sp else 20.sp, text, size.width.value - 32f)
        Text(context.getString(if (over) R.string.widget_over_days else R.string.widget_left_days, days), style = style(12.sp, dim), maxLines = 1)
        Spacer(GlanceModifier.height(6.dp))
        Bar()
    }
    Frame(GlanceTheme.colors.primaryContainer, pad.clickable(open(context, "insights"))) {
        if (oneLine) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Pesos(left.leftMinor, 16.sp, text, size.width.value - 32f,
                    if (size.width >= 180.dp) " " + context.getString(if (over) R.string.widget_over else R.string.widget_left) else "")
            }
            return@Frame
        }
        if (compact) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Pesos(left.leftMinor, 16.sp, text, size.width.value - 32f,
                    if (size.width >= 180.dp) " " + context.getString(if (over) R.string.widget_over else R.string.widget_left) else "")
                Spacer(GlanceModifier.height(4.dp))
                Bar()
            }
            return@Frame
        }
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (size.height >= 170.dp) {
                Text(context.getString(R.string.widget_budget_label), style = style(16.sp, text, FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.height(8.dp))
            }
            if (size.height >= 170.dp || (!largeText && left.pendingMinor == 0L)) {
                // Narrow widgets drop "Biweekly ·" so the dates survive.
                val label = periodLabel(data.progress?.cadence?.takeIf { follow } ?: config.cadence, left.period)
                Text(if (wide) label else label.substringAfter(" · "), style = style(12.sp, dim), maxLines = 1)
                Spacer(GlanceModifier.height(2.dp))
            }
            Summary(GlanceModifier.fillMaxWidth())
            if (size.height >= 170.dp) {
                Spacer(GlanceModifier.height(8.dp))
                Details()
            } else if (left.pendingMinor > 0 && size.width >= 180.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusMark(false, 14.dp, tint = text)
                    Spacer(GlanceModifier.width(6.dp))
                    Text(context.getString(R.string.widget_amount_pending, money(left.pendingMinor)), style = style(12.sp, text), maxLines = 1)
                }
            } else if (left.pendingMinor > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusMark(false, 14.dp, tint = text)
                    Spacer(GlanceModifier.width(6.dp))
                    Text(context.getString(R.string.widget_pending), style = style(12.sp, text), maxLines = 1)
                }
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
