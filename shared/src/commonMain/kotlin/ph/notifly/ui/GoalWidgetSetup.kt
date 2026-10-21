package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_close
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.GoalStatus
import ph.notifly.ui.theme.Space

/**
 * Picks the goal a Savings goal widget shows. [goals] are the choices, already filtered to goals in progress.
 * [quiet] (App Lock or hidden amounts) drops the plan lines, since the launcher opens this without unlocking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalWidgetSetup(goals: List<GoalStatus>, initialGoalId: Long?, quiet: Boolean, onSave: (Long) -> Unit, onClose: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf(initialGoalId?.takeIf { id -> goals.any { it.goal.id == id } }) }

    FoldableRegion(Modifier.fillMaxSize()) {
        Scaffold(topBar = {
            TopAppBar(title = { Text("Savings goal") }, navigationIcon = {
                IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.symbol_close), contentDescription = "Close") }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                Text("Shows one goal on your home screen. Tap the widget to open it.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    goals.forEach { status ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(selected == status.goal.id, role = Role.RadioButton) { selected = status.goal.id },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == status.goal.id, onClick = null)
                            Column(Modifier.padding(start = Space.sm)) {
                                Text(status.goal.name, style = MaterialTheme.typography.bodyLarge)
                                if (!quiet) Text(planLine(status, hidden = false), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { selected?.let(onSave) }, enabled = selected != null) { Text("Save") }
                }
            }
        }
    }
}
