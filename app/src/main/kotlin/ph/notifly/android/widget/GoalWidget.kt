package ph.notifly.android.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.ColorFilter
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
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalEntry
import ph.notifly.domain.model.GoalEntryKind
import ph.notifly.domain.model.GoalPlan
import ph.notifly.domain.model.GoalStatus
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.WeekendRule
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.ui.goalPercent
import ph.notifly.ui.money
import ph.notifly.ui.planLine

/** The goal a Savings goal widget shows; written by GoalWidgetSetupActivity. */
internal val GoalIdKey = longPreferencesKey("goal_id")

/** RemoteViews carries bitmap bytes within a Binder transaction limit, so covers are decoded small. */
private const val COVER_MAX_SIDE = 300

/** Smallest power-of-two sample that keeps the longest side at or under [maxSide]. */
internal fun coverSampleSize(width: Int, height: Int, maxSide: Int = COVER_MAX_SIDE): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxSide) sample *= 2
    return sample
}

private fun decodeCover(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = coverSampleSize(bounds.outWidth, bounds.outHeight) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** Glance cannot clip images before API 31, so the cover is center-cropped and rounded in the bitmap itself. */
internal fun roundedCover(source: Bitmap, sidePx: Int, radiusPx: Float): Bitmap {
    val scale = sidePx.toFloat() / minOf(source.width, source.height)
    val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate((sidePx - source.width * scale) / 2f, (sidePx - source.height * scale) / 2f)
        })
    }
    val bitmap = Bitmap.createBitmap(sidePx, sidePx, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).drawRoundRect(RectF(0f, 0f, sidePx.toFloat(), sidePx.toFloat()), radiusPx, radiusPx,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
    return bitmap
}

/** DESIGN.md `chip` radius, the small shape the app's goal thumbnail uses. */
private const val COVER_RADIUS_DP = 10f

private val PreviewGoals = listOf("Trip to Cebu", "Emergency fund", "New laptop")

private data class GoalData(val goals: List<Goal>, val entries: List<GoalEntry>, val schedule: PaySchedule?, val look: Look, val pinSet: Boolean)

open class GoalWidget(private val multiple: Boolean = false) : GlanceAppWidget(), KoinComponent {
    private val goals: GoalRepository by inject()
    private val preferences: AppPreferences by inject()

    override val sizeMode = if (multiple) SizeMode.Responsive(setOf(DpSize(250.dp, 110.dp), DpSize(250.dp, 220.dp), DpSize(250.dp, 330.dp))) else SizeMode.Responsive(setOf(DpSize(110.dp, 40.dp), DpSize(250.dp, 40.dp), DpSize(110.dp, 64.dp), DpSize(180.dp, 64.dp), DpSize(250.dp, 64.dp), DpSize(110.dp, 110.dp), DpSize(250.dp, 110.dp), DpSize(250.dp, 170.dp), DpSize(250.dp, 220.dp)))
    override val previewSizeMode = sizeMode

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val today = today()
        val now = Clock.System.now()
        val sample = GoalStatus(
            Goal(name = "Trip to Cebu", targetMinor = 50_000_00, plan = GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 2_500_00, createdAt = now, startedOn = today),
            listOf(GoalEntry(goalId = 0, kind = GoalEntryKind.SET_ASIDE, amountMinor = 18_000_00, on = today, createdAt = now)),
            PaySchedule.MonthDays(listOf(15, 30), WeekendRule.AS_SCHEDULED), today,
        )
        val schemes = schemes(context, Appearance())
        provideContent { WidgetTheme(schemes) { if (multiple) GoalsBody(PreviewGoals.map { name -> sample.copy(goal = sample.goal.copy(name = name)) }, false, schemes) else GoalCard(sample, photo = null, quiet = false, schemes = schemes) } }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = combine(goals.observeGoals(), goals.observeEntries(), preferences.paySchedule, looks(preferences), preferences.pinSet, ::GoalData)
        val seed = data.first()
        val setup = actionStartActivity(Intent(context, GoalWidgetSetupActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, GlanceAppWidgetManager(context).getAppWidgetId(id)))
        provideContent {
            val state by data.collectAsState(seed)
            val goalId = currentState<Preferences>()[GoalIdKey]
            val today by todayFlow().collectAsState(today())
            // Private widgets never read cover photos.
            val quiet = state.look.quiet || state.pinSet
            val coverId = goalId.takeUnless { quiet || multiple }
            val photo by remember(coverId) { coverFlow(coverId) }.collectAsState(null)
            val status = goalId?.let { id -> state.goals.firstOrNull { it.id == id } }?.let { GoalStatus(it, state.entries, state.schedule, today) }
            val schemes = schemes(LocalContext.current, state.look.appearance)
            WidgetTheme(schemes) {
                if (multiple) GoalsBody(ph.notifly.ui.GoalsState(statuses = state.goals.map { GoalStatus(it, state.entries, state.schedule, today) }).active, quiet, schemes)
                else GoalBody(goalId, status, photo, quiet, schemes, setup)
            }
        }
    }

    private fun coverFlow(goalId: Long?): Flow<Bitmap?> =
        if (goalId == null) flowOf(null)
        else goals.observeImage(goalId).map { bytes -> bytes?.let(::decodeCover) }.flowOn(Dispatchers.Default)
}

@Composable
internal fun GoalBody(goalId: Long?, status: GoalStatus?, photo: Bitmap?, quiet: Boolean, schemes: Schemes, setup: Action) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val oneLine = LocalSize.current.height < 64.dp
    val pad = GlanceModifier.padding(horizontal = 16.dp, vertical = if (oneLine) 4.dp else if (LocalSize.current.height < 110.dp) 8.dp else 16.dp)
    when {
        goalId == null -> Frame(GlanceTheme.colors.primaryContainer, pad.clickable(setup)) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (oneLine) Text(context.getString(R.string.widget_goal_setup_strip), style = style(12.sp, text), maxLines = 1)
                else {
                    Text(context.getString(R.string.widget_goal_label), style = style(16.sp, text, FontWeight.Medium), maxLines = 1)
                    Text(context.getString(R.string.widget_tap_setup), style = style(12.sp, dim), maxLines = 1)
                }
            }
        }
        status == null -> Frame(GlanceTheme.colors.primaryContainer, pad.clickable(open(context, "goals"))) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (oneLine) Text(context.getString(R.string.widget_goal_removed_strip), style = style(12.sp, text), maxLines = 1)
                else {
                    Text(context.getString(R.string.widget_goal_removed), style = style(16.sp, text, FontWeight.Medium), maxLines = 1)
                    Text(context.getString(R.string.widget_goal_see), style = style(12.sp, dim), maxLines = 1)
                }
            }
        }
        else -> GoalCard(status, photo, quiet, schemes)
    }
}

@Composable
private fun GoalCard(status: GoalStatus, photo: Bitmap?, quiet: Boolean, schemes: Schemes) {
    val context = LocalContext.current
    val size = LocalSize.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val oneLine = size.height < 64.dp
    val compact = size.height < 110.dp ||
        (context.resources.configuration.fontScale > 1.15f && size.height < 160.dp)
    val bigText = context.resources.configuration.fontScale > 1.15f
    val large = !compact && size.height >= if (bigText) 220.dp else 160.dp
    // A cover leaves no room for the name on the narrowest widget.
    val cover = photo.takeIf { size.width >= 160.dp }
    val pad = GlanceModifier.padding(horizontal = 16.dp, vertical = if (oneLine) 4.dp else if (compact) 8.dp else 16.dp)
    val side = if (oneLine) 24 else if (large) 64 else if (compact) 40 else 56
    val progressWidth = size.width.value - 32f
    Frame(GlanceTheme.colors.primaryContainer, pad.clickable(open(context, "goals"))) {
        if (large) {
            Column(GlanceModifier.fillMaxSize()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (cover != null) { GoalCover(cover, side); Spacer(GlanceModifier.width(12.dp)) }
                    Column(GlanceModifier.defaultWeight()) {
                        Text(status.goal.name, style = style(20.sp, text, FontWeight.Medium), maxLines = 1)
                        Text(planLine(status, quiet), style = style(14.sp, dim), maxLines = 2)
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                Text("${status.goalPercent()}%", style = style(28.sp, text, FontWeight.Medium), maxLines = 1)
                if (!quiet) {
                    Text(context.getString(R.string.widget_goal_saved_of, money(status.savedMinor), money(status.goal.targetMinor)), style = style(14.sp, text), maxLines = 2)
                    Spacer(GlanceModifier.height(8.dp))
                    GoalProgress(status.fraction, progressWidth)
                }
            }
            return@Frame
        }
        if (size.width < 180.dp && size.height >= 110.dp && cover == null) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Text(status.goal.name, style = style(14.sp, text, FontWeight.Medium), maxLines = 2)
                Text("${status.goalPercent()}%", style = style(12.sp, text, FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.height(4.dp))
                GoalProgress(status.fraction, progressWidth)
            }
            return@Frame
        }
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (cover != null) { GoalCover(cover, side); Spacer(GlanceModifier.width(12.dp)) }
            Column(GlanceModifier.defaultWeight()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(status.goal.name, modifier = GlanceModifier.defaultWeight(), style = style(if (compact) 14.sp else 16.sp, text, FontWeight.Medium), maxLines = 1)
                    Spacer(GlanceModifier.width(8.dp))
                    Text("${status.goalPercent()}%", style = style(12.sp, text, FontWeight.Medium), maxLines = 1)
                }
                if (!oneLine && (!compact || size.height >= 110.dp)) Text(planLine(status, quiet), style = style(12.sp, dim), maxLines = 1)
                if (!quiet && !oneLine) {
                    if (!compact) {
                        Spacer(GlanceModifier.height(4.dp))
                        Text(context.getString(R.string.widget_goal_saved_of, money(status.savedMinor), money(status.goal.targetMinor)), style = style(12.sp, text), maxLines = 1)
                    }
                    Spacer(GlanceModifier.height(6.dp))
                    GoalProgress(status.fraction, progressWidth - if (cover == null) 0f else side + 12f)
                }
            }
        }
    }
}

@Composable
private fun GoalCover(photo: Bitmap, sideDp: Int) {
    val density = LocalContext.current.resources.displayMetrics.density
    val cover = remember(photo, sideDp, density) { roundedCover(photo, (sideDp * density).toInt(), COVER_RADIUS_DP * density) }
    Image(ImageProvider(cover), contentDescription = null, modifier = GlanceModifier.size(sideDp.dp), contentScale = ContentScale.Crop)
}

class GoalWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GoalWidget()
}


class GoalsWidget : GoalWidget(multiple = true)

class GoalsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GoalsWidget()
}

internal fun visibleGoalCount(heightDp: Float): Int = ((heightDp - 48f) / 56f).toInt().coerceIn(1, 5)

@Composable
internal fun GoalsBody(statuses: List<GoalStatus>, quiet: Boolean, schemes: Schemes) {
    if (quiet) { PrivateWidget(); return }
    val context = LocalContext.current
    val text = GlanceTheme.colors.onPrimaryContainer
    val dim = text
    val largeText = context.resources.configuration.fontScale > 1.15f
    val compact = largeText && LocalSize.current.height < 160.dp
    val height = LocalSize.current.height.value
    val visible = statuses.take(visibleGoalCount(height / context.resources.configuration.fontScale))
    // Spare height is shared between rows so a short list still fills the widget.
    val rowGap = ((height - 80f - visible.size * if (compact) 38f else 52f) / visible.size.coerceAtLeast(1)).coerceIn(8f, 24f).dp
    Frame(GlanceTheme.colors.primaryContainer, GlanceModifier.padding(16.dp).clickable(open(context, "goals"))) {
        Column(GlanceModifier.fillMaxSize()) {
            Text(context.getString(R.string.widget_goals_label), style = style(16.sp, text, FontWeight.Medium), maxLines = 1)
            if (statuses.isEmpty()) {
                Spacer(GlanceModifier.height(8.dp))
                Text(context.getString(R.string.widget_goals_add), style = style(12.sp, dim), maxLines = 2)
            } else {
                visible.forEach { status ->
                    Column(GlanceModifier.fillMaxWidth()) {
                        Spacer(GlanceModifier.height(rowGap))
                        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(status.goal.name, modifier = GlanceModifier.defaultWeight(), style = style(15.sp, text), maxLines = 1)
                            Spacer(GlanceModifier.width(8.dp))
                            Text("${status.goalPercent()}%", style = style(12.sp, text, FontWeight.Medium), maxLines = 1)
                        }
                        if (!compact) Text(context.getString(R.string.widget_goal_of, money(status.savedMinor), money(status.goal.targetMinor)), style = style(12.sp, dim), maxLines = 1)
                        Spacer(GlanceModifier.height(4.dp))
                        GoalProgress(status.fraction, LocalSize.current.width.value - 32f)
                    }
                }
            }
        }
    }
}

/** Glance's platform ProgressBar has no M3 gap or stop marker; tint masks so launcher theme changes still work. */
@Composable
private fun GoalProgress(progress: Float, widthDp: Float) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val width = (widthDp * density).toInt().coerceAtLeast(1)
    val height = (4f * density).toInt().coerceAtLeast(1)
    val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    val active = remember(progress, width, height, rtl) { goalProgressMask(progress, width, height, false, rtl) }
    val track = remember(progress, width, height, rtl) { goalProgressMask(progress, width, height, true, rtl) }
    Box(GlanceModifier.fillMaxWidth().height(4.dp)) {
        Image(ImageProvider(track), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer))
        Image(ImageProvider(active), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
    }
}

/** Same rounded geometry as Material3 LinearProgressIndicator: 4dp track, gap and stop. */
internal fun goalProgressMask(progress: Float, width: Int, height: Int, track: Boolean, rtl: Boolean = false): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (rtl) canvas.scale(-1f, 1f, width / 2f, height / 2f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = height.toFloat()
        strokeCap = Paint.Cap.ROUND
        // RemoteViews tint drops color alpha; retain the app's 16% track opacity in the mask.
        alpha = if (track) 41 else 255
    }
    val fraction = progress.coerceIn(0f, 1f)
    val cap = minOf(height / 2f, width / 2f)
    val start = if (track) fraction + minOf(fraction, 2f * height / width) else 0f
    val end = if (track) 1f else fraction
    if (start < end) canvas.drawLine((start * width).coerceIn(cap, width - cap), height / 2f,
        (end * width).coerceIn(cap, width - cap), height / 2f, paint)
    if (!track) canvas.drawCircle(width - cap, height / 2f, cap, paint)
    return bitmap
}
