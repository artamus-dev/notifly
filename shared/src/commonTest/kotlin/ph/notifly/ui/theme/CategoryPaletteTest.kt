package ph.notifly.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CategoryPaletteTest {
    private val seeds = listOf(Color(0xFF7443E6), Color(0xFF22684B), Color(0xFF8F4C38), Color(0xFF808080), Color(0xFFFFFFFF))

    @Test fun sankeyReservesCoolHuesForIncomeAcrossThemes() {
        NotiflyPalette.entries.forEach { palette ->
            listOf(false, true).forEach { dark ->
                val scheme = schemeFor(palette, dark)
                val accents = if (palette == NotiflyPalette.Wallpaper) scheme.financialAccents(dark) else accentsFor(palette, dark)
                val (income, expense) = accents.sankeyPalettes()
                assertTrue(income.isNotEmpty() && expense.isNotEmpty())
                assertTrue(income.none { it in expense })
                assertEquals(accents.categories.toSet(), (income + expense).toSet())
                fun hue(color: Color): Double {
                    val (_, a, b) = oklab(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble())
                    return (kotlin.math.atan2(b, a) * 180 / kotlin.math.PI + 360) % 360
                }
                listOf(125.0..175.0, 235.0..275.0, 275.0..325.0).forEach { band ->
                    assertTrue(income.any { hue(it) in band }, "$palette dark=$dark missing $band")
                }
                expense.forEach { assertTrue(hue(it) !in 125.0..175.0 && hue(it) !in 235.0..325.0) }
                listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest).forEach { surface ->
                    (income + expense).forEach { assertTrue(contrast(it, surface) >= 3f) }
                }
            }
        }
    }

    private fun distance(x: Color, y: Color): Double {
        val p = oklab(x.red.toDouble(), x.green.toDouble(), x.blue.toDouble())
        val q = oklab(y.red.toDouble(), y.green.toDouble(), y.blue.toDouble())
        return 100 * hypot(hypot(p.first - q.first, p.second - q.second), p.third - q.third)
    }

    private fun minDistance(colours: List<Color>) =
        colours.indices.minOf { i -> (i + 1 until colours.size).minOfOrNull { j -> distance(colours[i], colours[j]) } ?: Double.MAX_VALUE }

    private fun contrast(x: Color, y: Color) = (max(x.luminance(), y.luminance()) + 0.05f) / (min(x.luminance(), y.luminance()) + 0.05f)

    @Test fun wallpaperSeedsGiveSixteenDistinctCategoriesInBothModes() {
        seeds.forEach { seed ->
            listOf(false, true).forEach { dark ->
                val colours = categoryPalette(seed, dark)
                assertEquals(CATEGORY_COUNT, colours.size)
                assertEquals(CATEGORY_COUNT, colours.toSet().size)
                assertTrue(minDistance(colours) >= 6.0, "min distance ${minDistance(colours)} for $seed dark=$dark")
                assertTrue(minDistance(colours.take(8)) >= 7.0, "first eight ${minDistance(colours.take(8))} for $seed dark=$dark")
            }
        }
    }

    @Test fun dynamicAccentsExposeSixteenCategoriesReadableOnChartSurfaces() {
        listOf(false to lightColorScheme(), true to darkColorScheme()).forEach { (dark, scheme) ->
            val categories = scheme.financialAccents(dark).categories
            assertEquals(CATEGORY_COUNT, categories.size)
            listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest).forEach { surface ->
                categories.forEach { assertTrue(contrast(it, surface) >= 3f, "$it on $surface") }
            }
            assertTrue(minDistance(categories) >= 6.0, "dynamic min distance ${minDistance(categories)} dark=$dark")
        }
    }
}
