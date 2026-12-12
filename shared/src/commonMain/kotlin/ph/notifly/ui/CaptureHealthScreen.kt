package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_check_circle
import notifly.shared.generated.resources.symbol_info
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.HealthCheck
import ph.notifly.domain.model.HealthState
import ph.notifly.ui.theme.Space

/** Help for phones whose makers add their own sleep lists; Android exposes no way to read or change them. */
private val MAKER_HELP = listOf(
    "Samsung" to "Settings > Battery > Background usage limits. Remove Notifly from Sleeping apps and Deep sleeping apps, then add it to Never sleeping apps.",
    "Xiaomi, Redmi and POCO" to "Settings > Apps > Manage apps > Notifly. Turn on Autostart and set Battery saver to No restrictions.",
    "OPPO, realme and OnePlus" to "Settings > Battery > More settings, or App battery management > Notifly. Allow background activity and auto launch.",
    "vivo and iQOO" to "Settings > Battery > Background power consumption management > Notifly. Allow high background power consumption.",
    "Huawei and Honor" to "Settings > Battery > App launch > Notifly. Turn off Manage automatically, then allow auto-launch and run in background.",
)

/**
 * Shows what Notifly can verify about capture and how to recover. [checks] come from `captureHealthChecks`;
 * [openAccess] and [openBattery] open the matching Android screens. Maker help is advice, not a status.
 */
@Composable
fun CaptureHealthScreen(
    checks: List<HealthCheck>,
    openAccess: () -> Unit,
    openBattery: () -> Unit,
    openAllowedApps: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
        contentPadding = PaddingValues(bottom = Space.xxl + LocalBottomNavigationClearance.current),
    ) {
        item { SettingsSection("What Notifly can check") }
        item {
            SettingsGroup {
                checks.forEach { check ->
                    val fix = when (check.title) {
                        "Notification access" -> openAccess.takeIf { check.state != HealthState.OK }
                        "Allowed apps" -> openAllowedApps.takeIf { check.state != HealthState.OK }
                        "Battery" -> openBattery.takeIf { check.state != HealthState.OK }
                        else -> null
                    }
                    SettingsRow(
                        check.title, check.detail, onClick = fix,
                        leadingContent = {
                            Icon(painterResource(if (check.state == HealthState.OK) Res.drawable.symbol_check_circle else Res.drawable.symbol_info),
                                when (check.state) { HealthState.OK -> "Good"; HealthState.ACTION -> "Needs action"; HealthState.INFO -> "For information" },
                                tint = if (check.state == HealthState.ACTION) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                    )
                }
            }
        }
        item { SettingsSection("If alerts stop on your phone") }
        item {
            Text("Some phone makers add their own sleep lists. Android doesn't let Notifly read or change them, so these can't be checked here.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            SettingsGroup {
                MAKER_HELP.forEach { (maker, steps) -> SettingsRow(maker, steps) }
            }
        }
    }
}
