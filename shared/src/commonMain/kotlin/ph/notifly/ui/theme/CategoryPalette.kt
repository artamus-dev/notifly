package ph.notifly.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal const val CATEGORY_COUNT = 16
private const val CATEGORY_CHROMA = 0.14
// Mirrors tools/generate_colors.py: bit-reversed hue slots, first eight at the high lightness band, the rest interleaved at the low one.
private val CATEGORY_SLOTS = intArrayOf(0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15)

/** Sixteen categorical colours rotated around [seed]'s Oklch hue, for themes (wallpaper) whose hues are not known ahead of time. */
internal fun categoryPalette(seed: Color, dark: Boolean): List<Color> {
    val (high, low) = if (dark) 0.82 to 0.68 else 0.55 to 0.45
    val (_, a, b) = oklab(seed.red.toDouble(), seed.green.toDouble(), seed.blue.toDouble())
    val hue = atan2(b, a)
    return CATEGORY_SLOTS.mapIndexed { rank, slot ->
        inGamut(if (rank < CATEGORY_COUNT / 2) high else low, hue + slot * 2 * PI / CATEGORY_COUNT)
    }
}

/** Reserve green, blue and purple chart hues for income; spending uses the remaining hues. */
internal fun NotiflyAccents.sankeyPalettes(): Pair<List<Color>, List<Color>> = categories.partition { color ->
    val (_, a, b) = oklab(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble())
    val hue = (atan2(b, a) * 180 / PI + 360) % 360
    hue in 125.0..175.0 || hue in 235.0..325.0
}

internal fun oklab(red: Double, green: Double, blue: Double): Triple<Double, Double, Double> {
    val r = decode(red); val g = decode(green); val b = decode(blue)
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return Triple(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

private fun decode(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
private fun encode(c: Double) = (if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1 / 2.4) - 0.055).coerceIn(0.0, 1.0)

private fun linear(lightness: Double, chroma: Double, hue: Double): DoubleArray {
    val a = chroma * cos(hue); val b = chroma * sin(hue)
    val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
    val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
    val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
    return doubleArrayOf(
        4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
    )
}

/** Highest chroma up to [CATEGORY_CHROMA] that stays inside sRGB, found by bisection. */
private fun inGamut(lightness: Double, hue: Double): Color {
    var low = 0.0; var high = CATEGORY_CHROMA
    if (linear(lightness, high, hue).all { it in 0.0..1.0 }) low = high
    else repeat(20) { val mid = (low + high) / 2; if (linear(lightness, mid, hue).all { it in 0.0..1.0 }) low = mid else high = mid }
    val (r, g, b) = linear(lightness, low, hue)
    return Color(encode(r).toFloat(), encode(g).toFloat(), encode(b).toFloat())
}
