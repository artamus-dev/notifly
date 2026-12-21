package ph.notifly.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular

/**
 * A line through [values], one slot per date, oldest first. Null values leave a gap; a segment touching a [partial]
 * point is dashed. [picked] gets a dot. Tapping picks the nearest point; TalkBack gets the same as custom actions.
 */
@Composable
private fun TrendLine(values: List<Long?>, partial: List<Boolean>, picked: Int, pick: (Int) -> Unit, description: String,
                      unit: String, height: Dp, grow: () -> Float) {
    val line = MaterialTheme.colorScheme.primary
    val guide = MaterialTheme.colorScheme.outlineVariant
    val present = values.filterNotNull()
    val n = values.size
    fun step(by: Int): Boolean {
        val next = generateSequence(picked + by) { it + by }.takeWhile { it in 0 until n }.firstOrNull { values[it] != null } ?: return false
        pick(next); return true
    }
    Canvas(Modifier.fillMaxWidth().height(height)
        .pointerInput(values) {
            detectTapGestures { tap ->
                val inset = 6.dp.toPx()
                val slot = if (n > 1) (size.width - inset * 2) / (n - 1) else 0f
                val nearest = values.indices.filter { values[it] != null }.minByOrNull { kotlin.math.abs(inset + it * slot - tap.x) }
                if (nearest != null) pick(nearest)
            }
        }
        .semantics {
            contentDescription = description
            customActions = listOf(
                CustomAccessibilityAction("Next $unit") { step(1) },
                CustomAccessibilityAction("Previous $unit") { step(-1) },
            )
        }
    ) {
        if (present.isEmpty()) return@Canvas
        val low = present.min()
        val high = present.max()
        val pad = 6.dp.toPx()
        val usable = size.height - pad * 2
        // Halves keep high - low inside Long for any pair of balances; a centavo of rounding never shows at chart scale.
        fun y(v: Long) = if (high == low) size.height / 2 else pad + usable * (1f - ratio(v / 2 - low / 2, high / 2 - low / 2))
        // Inset like y, so the picked dot at either end isn't clipped.
        fun x(i: Int) = if (n > 1) pad + (size.width - pad * 2) * i / (n - 1) else size.width / 2
        if (low < 0 && high > 0) drawLine(guide, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())))
        val reveal = grow()
        val width = 2.5.dp.toPx()
        val dashed = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (i in 0 until n - 1) {
            val a = values[i] ?: continue
            val b = values[i + 1] ?: continue
            if (reveal < (i + 1f) / n) break
            val path = Path().apply { moveTo(x(i), y(a)); lineTo(x(i + 1), y(b)) }
            drawPath(path, if (partial[i] || partial[i + 1]) line.copy(alpha = 0.6f) else line,
                style = Stroke(width, cap = StrokeCap.Round, pathEffect = if (partial[i] || partial[i + 1]) dashed else null))
        }
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            if (i == picked) {
                drawCircle(line, 5.dp.toPx(), Offset(x(i), y(v)))
            } else if (values.getOrNull(i - 1) == null && values.getOrNull(i + 1) == null) {
                drawCircle(line, 2.5.dp.toPx(), Offset(x(i), y(v)))
            }
        }
    }
}

private fun pointLabel(date: LocalDate, today: LocalDate) = if (date == today) "Today" else dateWithYear(date)

private fun itemNoun(count: Int) = if (count == 1) "1 account or debt" else "$count accounts and debts"

private fun NetItem.describe(): String = listOfNotNull(
    when (kind) {
        NetItemKind.ACCOUNT -> "Account"
        NetItemKind.CARD -> "Card debt"
        NetItemKind.DEBT_I_OWE -> "Debt you owe"
        NetItemKind.DEBT_OWED_TO_ME -> "Owed to you"
    },
    "Locked".takeIf { locked }, "Archived".takeIf { archived },
).joinToString(" · ")

/**
 * The net position of every tracked account and debt at the last 12 month-ends and today, with how much of it each
 * point can vouch for. Tapping a point picks it; the breakdown lists each item's part on that date.
 */
@Composable
internal fun NetPositionCard(trend: NetPositionTrend, hidden: Boolean, grow: () -> Float) {
    // The chart starts at the first date anything was tracked, so its left label matches the line.
    val points = trend.points.dropWhile { it.values.isEmpty() }.ifEmpty { listOf(trend.points.last()) }
    val today = points.last().date
    val zone = TimeZone.currentSystemDefault()
    var picked by remember(trend) { mutableIntStateOf(points.lastIndex) }
    var breakdown by remember { mutableStateOf(false) }
    val point = points[picked]
    val covered = point.values.size
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Net position", style = MaterialTheme.typography.titleMedium)
            if (trend.shown.isEmpty()) {
                Text("Set a balance on an account to start tracking your net position.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Text(money(point.totalMinor), style = MaterialTheme.typography.headlineSmall.tabular(),
                modifier = hiddenMoneyModifier(hidden))
            val coverage = when {
                covered == 0 -> "Nothing tracked yet"
                point.partial -> "Covers $covered of ${itemNoun(point.itemCount)}"
                else -> "Covers all ${itemNoun(point.itemCount)}"
            }
            Text("${pointLabel(point.date, today)} · $coverage", style = MaterialTheme.typography.bodySmall,
                color = if (point.partial) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            val values = points.map { p -> p.totalMinor.takeIf { p.values.isNotEmpty() } }
            val detail = if (hidden) "${pointLabel(point.date, today)}: Amount hidden. $coverage"
                else "${pointLabel(point.date, today)}: ${money(point.totalMinor)}. $coverage"
            Box(Modifier.padding(vertical = Space.sm)) {
                TrendLine(values, points.map { !it.values.keys.containsAll(points.last().values.keys) }, picked, { picked = it }, "Net position chart. $detail", "month", 120.dp, grow)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(dateWithYear(points.first().date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Today", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trend.change?.let { c ->
                Text("${signedMoney(c.changeMinor)} since ${dateWithYear(c.from)}, across the ${itemNoun(c.items)} tracked on both dates",
                    style = MaterialTheme.typography.bodyMedium.tabular(), modifier = Modifier.padding(top = Space.sm).then(hiddenMoneyModifier(hidden)))
            }
            Text("Your tracked accounts and debts, locked funds included, so it can differ from your Home balance. " +
                "Dashed lines mark dates when fewer were tracked than today. Only confirmed transactions count.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Space.sm))
            TextButton(onClick = { breakdown = !breakdown }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (breakdown) "Hide breakdown" else "Show breakdown")
            }
            if (breakdown) trend.items.forEach { item ->
                val value = point.values[item.key]
                ListItem(
                    headlineContent = { Text(item.name) },
                    supportingContent = {
                        Text(if (value != null) item.describe() else item.describe() + " · " + (item.coveredFrom
                            ?.let { "Tracked from ${dateWithYear(it.toLocalDateTime(zone).date)}" } ?: "Set a balance to include it"))
                    },
                    trailingContent = {
                        if (value != null) Text(signedMoney(value), style = MaterialTheme.typography.bodyLarge.tabular(),
                            color = if (value > 0) MaterialTheme.accents.income else MaterialTheme.colorScheme.onSurface,
                            modifier = hiddenMoneyModifier(hidden))
                        else Text("Not counted", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

/** [trend]'s balance (debt, for a card) at past month-ends; nothing shows until two points are covered. */
@Composable
internal fun AccountTrend(all: List<Pair<LocalDate, Long?>>, card: Boolean, hidden: Boolean, currency: String = "PHP") {
    val trend = all.dropWhile { it.second == null }
    if (trend.size < 2) return
    val values = trend.map { it.second }
    val today = trend.last().first
    var picked by remember(trend) { mutableIntStateOf(values.lastIndex) }
    val first = trend.first()
    val (date, value) = trend[picked]
    val noun = if (card) "Debt" else "Balance"
    val label = "$noun ${if (date == today) "today" else "on ${dateWithYear(date)}"}"
    Column(Modifier.padding(top = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text("$label: ${money(value ?: 0, currency)}", style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
        TrendLine(values, values.map { false }, picked, { picked = it },
            "$noun trend chart. " + if (hidden) "$label: Amount hidden" else "$label: ${money(value ?: 0, currency)}", "month", 56.dp) { 1f }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(dateWithYear(first.first), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Today", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
