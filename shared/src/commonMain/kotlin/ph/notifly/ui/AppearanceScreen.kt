package ph.notifly.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import ph.notifly.ui.theme.*

@Composable
internal fun AppearanceScreen(model: SettingsModel) {
    val state by model.state.collectAsState()
    val dark = state.themeMode.isDark()
    val wallpaper = platformDynamicColorScheme(dark)
    val palettes = rememberLazyListState()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val optionWidth = NotiflyPalette.entries.maxOf {
        with(density) { measurer.measure(AnnotatedString(it.name), labelStyle).size.width.toDp() }
    }.plus(Space.lg).coerceAtLeast(88.dp)
    LaunchedEffect(state.palette) { palettes.scrollToItem(state.palette.ordinal) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xxl),
    ) {
        item { ThemePreview(Modifier.padding(horizontal = Space.lg)) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Colour palette", Modifier.padding(horizontal = Space.lg), style = MaterialTheme.typography.titleMedium)
                LazyRow(
                    Modifier.selectableGroup(), state = palettes,
                    contentPadding = PaddingValues(horizontal = Space.lg),
                    horizontalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(NotiflyPalette.entries, key = { it.name }) { palette ->
                        val available = palette != NotiflyPalette.Wallpaper || wallpaper != null
                        val scheme = if (palette == NotiflyPalette.Wallpaper) wallpaper else schemeFor(palette, dark)
                        Column(
                            Modifier.width(optionWidth).clip(MaterialTheme.shapes.medium)
                                .selectable(state.palette == palette, enabled = available, role = Role.RadioButton,
                                    onClick = { model.palette(palette) })
                                .padding(vertical = Space.sm),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            Box(Modifier.size(72.dp).background(
                                if (state.palette == palette) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium),
                                contentAlignment = Alignment.Center) {
                                if (scheme != null) Canvas(Modifier.size(44.dp).clearAndSetSemantics {}) {
                                    listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.primaryContainer)
                                        .forEachIndexed { index, colour ->
                                            drawArc(colour, index * 90f, 90f, useCenter = true)
                                        }
                                }
                                if (state.palette == palette) Box(
                                    Modifier.size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(painterResource(Res.drawable.symbol_check), null,
                                        Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                            Text(palette.name, style = labelStyle, maxLines = 1,
                                color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(
                    if (state.palette == NotiflyPalette.Wallpaper && wallpaper == null) "Requires Android 12 · Using Ube"
                    else state.palette.hint,
                    Modifier.padding(horizontal = Space.lg), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (wallpaper == null && state.palette != NotiflyPalette.Wallpaper) Text(
                    "Wallpaper colours require Android 12", Modifier.padding(horizontal = Space.lg),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Column(Modifier.padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Theme mode", style = MaterialTheme.typography.titleMedium)
                ThemeModeChoices(state.themeMode, model::themeMode)
                Text("System follows your device’s light or dark setting.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ThemePreview(modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text("Sample preview", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Coffee", style = MaterialTheme.typography.titleMedium)
                    Text("Food & drinks", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(splitMoney("−₱180.00", MaterialTheme.accents.expense.copy(alpha = 0.55f)),
                    style = MaterialTheme.typography.titleMedium.tabular(), color = MaterialTheme.accents.expense)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                StatusMark(confirmed = true)
                Text("Confirmed", style = MaterialTheme.typography.bodyMedium)
            }
            Text("Sample budget · 65% used", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { 0.65f }, modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {})
        }
    }
}
