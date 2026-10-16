package ph.notifly.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class ExactMoneyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun visibleMoneyStaysExactDuringInterruptedUpdates() {
        var amount by mutableStateOf(68723349L)
        var hidden by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NotiflyTheme {
                CountUpMoney(amount, "exact-test", true, hidden, MaterialTheme.colorScheme.onSurface,
                    MaterialTheme.typography.bodySmall, Modifier.testTag("money"))
            }
        }
        fun check(value: Long) {
            compose.onNodeWithTag("money").assertTextEquals(money(value))
                .assertContentDescriptionEquals(money(value))
        }
        compose.mainClock.advanceTimeByFrame()
        check(68723349L)
        listOf(68723350L, -68723349L, Long.MAX_VALUE, Long.MIN_VALUE, 0L).forEach { value ->
            compose.runOnUiThread { amount = value }
            compose.mainClock.advanceTimeByFrame()
            check(value)
            compose.mainClock.advanceTimeBy(32)
            check(value)
        }
        compose.mainClock.advanceTimeBy(300)
        check(0L)
        compose.runOnUiThread { hidden = true }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("money").assertContentDescriptionEquals("Amount hidden")
    }
}
