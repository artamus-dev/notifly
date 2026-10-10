package ph.notifly.android.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.BudgetWidgetSetup
import ph.notifly.ui.theme.NotiflyTheme

/** Opened by the launcher when a Remaining budget widget is placed or reconfigured. */
class BudgetWidgetSetupActivity : ComponentActivity() {
    private val preferences: AppPreferences by inject()
    private val ledger: LedgerRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Backing out before Save must not leave a half-placed widget.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        lifecycleScope.launch {
            val glanceId = GlanceAppWidgetManager(this@BudgetWidgetSetupActivity).getGlanceIdBy(widgetId)
            val initial = getAppWidgetState(this@BudgetWidgetSetupActivity, PreferencesGlanceStateDefinition, glanceId).budgetConfig()
            val appearance = preferences.appearance.first()
            val quiet = preferences.hideAmounts.first() || preferences.pinSet.first()
            val paySchedule = preferences.paySchedule.first()
            val cap = ledger.observeFinancialConfiguration().first().monthlyCapMinor
            setContent {
                NotiflyTheme(appearance.palette, appearance.themeMode) {
                    BudgetWidgetSetup(initial, paySchedule, cap, quiet, onClose = ::finish, onSave = { config ->
                        lifecycleScope.launch {
                            updateAppWidgetState(this@BudgetWidgetSetupActivity, glanceId) { prefs ->
                                prefs[BudgetCadenceKey] = config.cadence.name
                                prefs[BudgetAnchorKey] = config.anchor.toEpochDays()
                                prefs[BudgetLimitKey] = config.limitMinor
                            }
                            BudgetWidget().update(this@BudgetWidgetSetupActivity, glanceId)
                            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                            finish()
                        }
                    })
                }
            }
        }
    }
}
