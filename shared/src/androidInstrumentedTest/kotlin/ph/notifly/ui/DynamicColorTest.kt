package ph.notifly.ui

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.financialAccents
import ph.notifly.ui.theme.platformDynamicColorScheme

@RunWith(AndroidJUnit4::class)
class DynamicColorTest {
    @get:Rule val compose = createComposeRule()

    @Test fun wallpaperRolePairsHaveAccessibleContrastInBothModes() {
        val schemes = mutableListOf<ColorScheme?>()
        compose.setContent {
            schemes.clear()
            schemes += platformDynamicColorScheme(false)
            schemes += platformDynamicColorScheme(true)
        }
        compose.runOnIdle {
            assertEquals(2, schemes.size)
            schemes.forEachIndexed { index, scheme ->
                assertEquals(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S, scheme != null)
                if (scheme != null) {
                    listOf(scheme.onSurface to scheme.surfaceContainer,
                        scheme.onPrimaryContainer to scheme.primaryContainer).forEach { (ink, surface) ->
                        val cents = splitMoney(68723349L, ink.copy(alpha = 0.55f)).spanStyles.last().item.color
                        assertContrast(cents.compositeOver(surface), surface)
                    }
                    assertContrast(scheme.onSurfaceVariant, scheme.surfaceContainerHigh)
                    val accents = scheme.financialAccents(dark = index == 1)
                    listOf(scheme.surface, scheme.surfaceContainerLow).forEach { surface ->
                        assertContrast(accents.income, surface)
                        assertContrast(accents.expense, surface)
                    }
                    assertContrast(accents.onIncomeContainer, accents.incomeContainer)
                    assertContrast(accents.onExpenseContainer, accents.expenseContainer)
                    assertContrast(accents.onConfirmed, accents.confirmed)
                    listOf(accents.utilizationAttention, accents.utilizationWarning, accents.utilizationAlert).forEach {
                        assertContrast(it, scheme.surfaceContainer)
                        assertContrast(it, scheme.surfaceContainerHighest, minimum = 3f)
                    }
                    listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest).forEach { background ->
                        (accents.chart + accents.categories).forEach { foreground ->
                            assertContrast(foreground, background, minimum = 3f)
                        }
                    }
                }
            }
        }
    }

    private fun assertContrast(foreground: Color, background: Color, minimum: Float = 4.5f) {
        val first = foreground.luminance()
        val second = background.luminance()
        val ratio = (max(first, second) + 0.05f) / (min(first, second) + 0.05f)
        assertTrue("Dynamic role contrast was $ratio (minimum $minimum)", ratio >= minimum)
    }
}
