package ph.notifly.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_check_circle
import notifly.shared.generated.resources.symbol_close
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.Transaction
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.balance
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.voice

/** Progress row (4dp bar, 48dp close button, 8dp padding twice) that slide content must clear. */
private val YearTopBarClearance = 64.dp
private val YearSlideMaxWidth = 480.dp
private val LocalYearEntrance = staticCompositionLocalOf { 1f }

/** Lets a full-bleed screen say whether the system bars sit over a dark surface; null returns them to the theme. */
internal val LocalSystemBarsDark = staticCompositionLocalOf<(Boolean?) -> Unit> { {} }

private class YearSlide(val container: Color, val onContainer: Color, val content: @Composable (YearInsights, Boolean) -> Unit)

/**
 * Full-screen story of one calendar year. Slides with no data are left out; nothing here can be shared, so
 * amounts and titles stay on screen. Taps on the left or right third step; swiping works too.
 */
@Composable
fun YearReviewScreen(model: YearModel, animated: Boolean, onBudgets: () -> Unit, onClose: () -> Unit) {
    val read by model.readState.collectAsState()
    Box(Modifier.fillMaxSize()) {
        ReadContent(model, Modifier.fillMaxSize()) { YearReviewScreenContent(model, animated, onBudgets, onClose) }
        if (read.failed && !read.loaded) TextButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()) { Text("Close") }
    }
}

@Composable
private fun YearReviewScreenContent(model: YearModel, animated: Boolean, onBudgets: () -> Unit, onClose: () -> Unit) {
    val s by model.state.collectAsState()
    val y = s.insights ?: return
    val hidden = s.hideAmounts
    val scheme = MaterialTheme.colorScheme
    val slides = buildList {
        add(YearSlide(scheme.primaryContainer, scheme.onPrimaryContainer) { year, h -> CoverSlide(year, h) })
        if (s.progress.wins.isNotEmpty()) add(YearSlide(scheme.surfaceContainerHigh, scheme.onSurface) { _, h -> WinsSlide(s.progress.wins, h) })
        s.progress.goals?.let { g -> add(YearSlide(scheme.tertiaryContainer, scheme.onTertiaryContainer) { _, h -> GoalsSlide(g, h, animated) }) }
        if (s.progress.paidOff.isNotEmpty()) add(YearSlide(scheme.primaryContainer, scheme.onPrimaryContainer) { _, h -> PaidOffSlide(s.progress.paidOff, h, animated) })
        if (y.confirmed > 0) add(YearSlide(scheme.surfaceContainerHigh, scheme.onSurface) { year, h -> MoneySlide(year, h) })
        if (y.monthlySpend.any { (it ?: 0L) > 0L }) add(YearSlide(scheme.tertiaryContainer, scheme.onTertiaryContainer) { year, h -> MonthsSlide(year, h) })
        if (y.categories.isNotEmpty()) add(YearSlide(scheme.secondaryContainer, scheme.onSecondaryContainer) { year, h -> CategoriesSlide(year, h) })
        if (y.frequent != null) add(YearSlide(scheme.inverseSurface, scheme.inverseOnSurface) { year, h -> FrequentSlide(year, h) })
        if (y.largest != null) add(YearSlide(scheme.primaryContainer, scheme.onPrimaryContainer) { year, h -> LargestSlide(year, h) })
        if (y.busiestWeekday != null) add(YearSlide(scheme.tertiaryContainer, scheme.onTertiaryContainer) { year, h -> RhythmSlide(year, h) })
        if (y.captured > 0) add(YearSlide(scheme.surfaceContainerHigh, scheme.onSurface) { year, h -> CapturedSlide(year, h) })
        add(YearSlide(scheme.secondaryContainer, scheme.onSecondaryContainer) { _, _ -> SuggestionsSlide(s.progress.suggestions, onBudgets) })
        add(YearSlide(scheme.inverseSurface, scheme.inverseOnSurface) { year, h -> ReceiptSlide(year, h) })
    }
    val pager = rememberPagerState(pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val position = pager.currentPage.coerceIn(0, slides.lastIndex)
    val current = slides[position]
    val setBarsDark = LocalSystemBarsDark.current
    val slideDark = current.container.luminance() < 0.5f
    DisposableEffect(slideDark) {
        setBarsDark(slideDark)
        onDispose { setBarsDark(null) }
    }
    val background by animateColorAsState(current.container, if (animated) tween(400) else snap())
    fun step(delta: Int) {
        val target = pager.currentPage + delta
        if (target in slides.indices) scope.launch { if (animated) pager.animateScrollToPage(target) else pager.scrollToPage(target) }
    }
    Box(Modifier.fillMaxSize().background(background)
        .semantics {
            stateDescription = "Slide ${position + 1} of ${slides.size}"
            customActions = listOf(
                CustomAccessibilityAction("Next slide") { step(1); true },
                CustomAccessibilityAction("Previous slide") { step(-1); true },
            )
        }
        .pointerInput(slides.size, animated) {
            detectTapGestures { offset ->
                when {
                    offset.x < size.width / 3f -> step(-1)
                    offset.x > size.width * 2f / 3f -> step(1)
                }
            }
        }
    ) {
        // The full-bleed background and tap-to-step stay across the whole window; the slides and
        // controls stay inside one hinge-free region so a spread never straddles the crease.
        FoldableRegion(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                val slide = slides[page]
                val enter = remember(page) { Animatable(if (animated) 0f else 1f) }
                LaunchedEffect(page, animated, pager.settledPage) {
                    if (!animated) enter.snapTo(1f)
                    else if (page == pager.settledPage) enter.animateTo(1f, tween(500, easing = EmphasizedDecelerate))
                }
                CompositionLocalProvider(LocalContentColor provides slide.onContainer, LocalYearEntrance provides enter.value) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(start = Space.xxl, end = Space.xxl, top = YearTopBarClearance, bottom = 80.dp),
                        contentAlignment = Alignment.Center) {
                        Column(Modifier.widthIn(max = YearSlideMaxWidth).fillMaxWidth().verticalScroll(rememberScrollState())) {
                            slide.content(y, hidden)
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalContentColor provides current.onContainer) {
                Row(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                    .widthIn(max = YearSlideMaxWidth).fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { step(-1) }, enabled = position > 0,
                        colors = ButtonDefaults.textButtonColors(contentColor = current.onContainer)) { Text("Previous") }
                    Text("${position + 1} / ${slides.size}", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { if (position == slides.lastIndex) onClose() else step(1) },
                        colors = ButtonDefaults.textButtonColors(contentColor = current.onContainer)) {
                        Text(if (position == slides.lastIndex) "Done" else "Next")
                    }
                }
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = Space.lg, vertical = Space.sm),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        slides.indices.forEach { index ->
                            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape)
                                .background(current.onContainer.copy(alpha = if (index <= position) 1f else 0.25f)))
                        }
                    }
                    IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.symbol_close), contentDescription = "Close year review") }
                }
            }
        }
    }
}

private val MONTH_FULL_NAMES = Month.entries.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
private val MONTH_NAMES =Month.entries.map { it.name.take(3).lowercase().replaceFirstChar { c -> c.uppercase() } }

@Composable
private fun CoverSlide(y: YearInsights, hidden: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(if (y.toDate) "Your ${y.year} so far." else "Your ${y.year}, checked.", style = MaterialTheme.typography.voice)
        Text("${y.confirmed} confirmed ${if (y.confirmed == 1) "transaction" else "transactions"}",
            style = MaterialTheme.typography.titleMedium.tabular())
        Text("The little wins belong here, too.", style = MaterialTheme.typography.bodyLarge)
        Text("Based on your confirmed records. Missing entries can change the picture.", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MoneySlide(y: YearInsights, hidden: Boolean) {
    val net = y.flow.net
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Money in", style = MaterialTheme.typography.titleMedium)
        Text(money(y.flow.income), style = MaterialTheme.typography.balance, modifier = hiddenMoneyModifier(hidden))
        Text("Money out", style = MaterialTheme.typography.titleMedium)
        Text(money(y.flow.spent), style = MaterialTheme.typography.titleLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
        Text("Net ${signedMoney(net)}", style = MaterialTheme.typography.titleLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
        if (y.flow.income > 0L && net > 0L) {
            Text("You kept ${net * 100 / y.flow.income}% of what came in.", style = MaterialTheme.typography.bodyLarge,
                modifier = hiddenMoneyModifier(hidden))
        }
    }
}

@Composable
private fun MonthsSlide(y: YearInsights, hidden: Boolean) {
    val values = y.monthlySpend
    val peakIndex = values.indices.maxBy { values[it] ?: 0L }
    val peak = values[peakIndex] ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Month by month", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().height(180.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            values.forEachIndexed { index, value ->
                val description = "${MONTH_FULL_NAMES[index]}, " + when {
                    value == null -> "not yet"
                    hidden -> "amount hidden"
                    else -> money(value)
                }
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = description },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (value != null) Box(Modifier.fillMaxWidth().height(maxOf(ratio(value, peak) * 150f, 2f).dp)
                        .clip(MaterialTheme.shapes.extraSmall).background(LocalContentColor.current.copy(alpha = if (index == peakIndex) 1f else 0.5f)))
                    Text(MONTH_NAMES[index].take(1), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (peak > 0L) Text("Costliest: ${MONTH_NAMES[peakIndex]} · ${money(peak)}", style = MaterialTheme.typography.bodyLarge.tabular(),
            modifier = hiddenMoneyModifier(hidden))
    }
}

@Composable
private fun CategoriesSlide(y: YearInsights, hidden: Boolean) {
    val top = y.categories.first()
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Your biggest category", style = MaterialTheme.typography.titleMedium)
        Text(top.category, style = MaterialTheme.typography.voice)
        Text(money(top.spent), style = MaterialTheme.typography.balance, modifier = hiddenMoneyModifier(hidden))
        if (y.flow.spent > 0L) Text("${top.spent * 100 / y.flow.spent}% of what you spent", style = MaterialTheme.typography.bodyLarge,
            modifier = hiddenMoneyModifier(hidden))
        y.categories.take(5).forEach { c ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.category, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(money(c.spent), style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                }
                Meter(ratio(c.spent, top.spent), LocalContentColor.current)
            }
        }
    }
}

@Composable
private fun FrequentSlide(y: YearInsights, hidden: Boolean) {
    val place = y.frequent ?: return
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("The place you paid most", style = MaterialTheme.typography.titleMedium)
        Text(place.title, style = MaterialTheme.typography.voice)
        Text("You paid ${place.count} ${if (place.count == 1) "time" else "times"}, ${money(place.total)} in all.",
            style = MaterialTheme.typography.bodyLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
    }
}

@Composable
private fun LargestSlide(y: YearInsights, hidden: Boolean) {
    val row: Transaction = y.largest ?: return
    val date = row.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Your biggest single expense", style = MaterialTheme.typography.titleMedium)
        Text(money(row.amountMinor), style = MaterialTheme.typography.balance, modifier = hiddenMoneyModifier(hidden))
        Text("${row.title} · ${shortDate(date)}", style = MaterialTheme.typography.bodyLarge, modifier = hiddenMoneyModifier(hidden))
    }
}

@Composable
private fun RhythmSlide(y: YearInsights, hidden: Boolean) {
    val day = y.busiestWeekday ?: return
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Your rhythm", style = MaterialTheme.typography.titleMedium)
        Text("${day.day.name.lowercase().replaceFirstChar { it.uppercase() }}s cost you the most.", style = MaterialTheme.typography.voice)
        Text("${money(day.spent)} spent on ${day.day.name.lowercase().replaceFirstChar { it.uppercase() }}s in all.",
            style = MaterialTheme.typography.bodyLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
        Text("${y.noSpendDays} of ${y.elapsedDays} days had no recorded spending.", style = MaterialTheme.typography.bodyLarge.tabular())
    }
}

@Composable
private fun CapturedSlide(y: YearInsights, hidden: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("Captured for you", style = MaterialTheme.typography.titleMedium)
        Text("${y.captured} of ${y.confirmed}", style = MaterialTheme.typography.balance)
        Text("came from notifications you allowed, then were checked by you.", style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ReceiptSlide(y: YearInsights, hidden: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("One small step is still a step.", style = MaterialTheme.typography.voice)
        listOfNotNull(
            "${y.confirmed} ${if (y.confirmed == 1) "transaction" else "transactions"} confirmed",
            if (y.captured > 0) "${y.captured} from notifications" else null,
            "${y.categories.size} ${if (y.categories.size == 1) "category" else "categories"} used",
            "${y.elapsedDays} calendar days in this review",
        ).forEach { line ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(20.dp))
                Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.sm))
            }
        }
    }
}

@Composable
private fun WinsSlide(wins: List<YearWin>, hidden: Boolean) {
    val entrance = LocalYearEntrance.current
    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Text("Small wins. Yours.", style = MaterialTheme.typography.voice)
        wins.forEach { win ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(24.dp).graphicsLayer {
                            scaleX = 0.8f + entrance * 0.2f
                            scaleY = scaleX
                            rotationZ = -12f * (1f - entrance)
                        }, tint = MaterialTheme.colorScheme.primary)
                        Text(win.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    }
                    win.amountMinor?.let { Text(money(it), style = MaterialTheme.typography.titleLarge.tabular(),
                        modifier = hiddenMoneyModifier(hidden)) }
                    Text(win.detail, style = MaterialTheme.typography.bodyMedium, modifier = hiddenMoneyModifier(hidden))
                }
            }
        }
        Text("From recorded activity; gaps aren't a win or a setback.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GoalsSlide(g: YearGoals, hidden: Boolean, animated: Boolean) {
    val entrance = LocalYearEntrance.current
    val scheme = MaterialTheme.colorScheme
    Box {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text("Goals", style = MaterialTheme.typography.labelLarge)
            Text("You set aside", style = MaterialTheme.typography.headlineLarge)
            Text(money(g.netSetAsideMinor), style = MaterialTheme.typography.balance, modifier = hiddenMoneyModifier(hidden))
            if (g.reached.isNotEmpty()) {
                Text("Reached this year", style = MaterialTheme.typography.titleMedium)
                g.reached.forEach { goal ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(24.dp).graphicsLayer {
                            scaleX = 0.8f + entrance * 0.2f
                            scaleY = scaleX
                            rotationZ = -12f * (1f - entrance)
                        }, tint = scheme.primary)
                        Text(goal.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(money(goal.targetMinor), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                }
            }
            if (g.active.isNotEmpty()) {
                Text("Still going", style = MaterialTheme.typography.titleMedium)
                g.active.forEach { goal ->
                    val fraction = ratio(goal.setAsideMinor, goal.targetMinor)
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(goal.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium.tabular(),
                                modifier = hiddenMoneyModifier(hidden))
                        }
                        LinearProgressIndicator(progress = { fraction * entrance }, modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.accents.confirmed, trackColor = scheme.surfaceContainerHighest)
                    }
                }
            }
        }
        if (g.reached.isNotEmpty()) ConfettiBurst(playKey = "year-goals", animated = animated, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun PaidOffSlide(items: List<YearPaidOff>, hidden: Boolean, animated: Boolean) {
    val entrance = LocalYearEntrance.current
    val scheme = MaterialTheme.colorScheme
    val owe = items.filter { it.direction == DebtDirection.I_OWE }
    val collected = items.filter { it.direction == DebtDirection.OWED_TO_ME }
    val headline = when (owe.size) {
        0 -> "Paid back in full"
        1 -> "You paid off ${owe[0].name}"
        else -> "You paid off ${owe.size} debts"
    }
    Box {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text("Debts", style = MaterialTheme.typography.labelLarge)
            Text(headline, style = MaterialTheme.typography.voice)
            owe.forEach { debt ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(24.dp).graphicsLayer {
                        scaleX = 0.8f + entrance * 0.2f
                        scaleY = scaleX
                        rotationZ = -12f * (1f - entrance)
                    }, tint = scheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(debt.name, style = MaterialTheme.typography.titleMedium)
                        Text(shortDate(debt.on), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (debt.paidMinor > 0) Text(money(debt.paidMinor), style = MaterialTheme.typography.titleLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
                }
            }
            if (collected.isNotEmpty()) {
                Text("Collected", style = MaterialTheme.typography.titleMedium)
                collected.forEach { debt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(debt.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (debt.paidMinor > 0) Text(money(debt.paidMinor), style = MaterialTheme.typography.bodyLarge.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                }
            }
        }
        if (owe.isNotEmpty()) ConfettiBurst(playKey = "year-paid-off", animated = animated, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun SuggestionsSlide(suggestions: List<YearSuggestion>, onBudgets: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxl)) {
        Text("Your next small step.", style = MaterialTheme.typography.voice)
        Text("Pick one. You don't need a whole new you.", style = MaterialTheme.typography.bodyLarge)
        suggestions.forEach { suggestion ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(suggestion.title, style = MaterialTheme.typography.titleMedium)
                Text(suggestion.detail, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Button(onClick = onBudgets) { Text("Open budgets") }
    }
}
