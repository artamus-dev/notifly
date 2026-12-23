package ph.notifly.android.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.android.ext.android.inject
import ph.notifly.android.R
import ph.notifly.android.protectFinancialDataFollowingLock
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.domain.model.GoalStatus
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.ui.GoalWidgetSetup
import ph.notifly.ui.GoalsState
import ph.notifly.ui.rememberSensitiveAction
import ph.notifly.ui.theme.NotiflyTheme

/** Opened by the launcher when a Savings goal widget is placed or reconfigured. */
class GoalWidgetSetupActivity : ComponentActivity() {
    private val goals: GoalRepository by inject()
    private val preferences: AppPreferences by inject()
    private var authorized by mutableStateOf(false)
    private data class Setup(val glanceId: androidx.glance.GlanceId, val initial: Long?, val quiet: Boolean, val choices: List<GoalStatus>)

    override fun onStop() {
        if (!isChangingConfigurations) authorized = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        protectFinancialDataFollowingLock(preferences)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Backing out before Save must not leave a half-placed widget.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        // An explicit launch can name a removed widget or another app's; Glance throws for both.
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider
        if (provider?.packageName != packageName || provider.className != GoalWidgetReceiver::class.java.name) { finish(); return }
        setContent {
            val appearance by androidx.compose.runtime.produceState(Appearance()) {
                try { value = preferences.appearance.first() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { }
            }
            NotiflyTheme(appearance.palette, appearance.themeMode) {
                val authorize = rememberSensitiveAction(onCancel = ::finish)
                LaunchedEffect(authorized) { if (!authorized) authorize { authorized = true } }
                if (authorized) {
                    val setup by androidx.compose.runtime.produceState<Setup?>(null, authorized) {
                        try {
                            val glanceId = GlanceAppWidgetManager(this@GoalWidgetSetupActivity).getGlanceIdBy(widgetId)
                            val initial = getAppWidgetState(this@GoalWidgetSetupActivity, PreferencesGlanceStateDefinition, glanceId)[GoalIdKey]
                            val quiet = preferences.hideAmounts.first() || preferences.pinSet.first()
                            val schedule = preferences.paySchedule.first()
                            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
                            val entries = goals.observeEntries().first()
                            val choices = GoalsState(statuses = goals.observeGoals().first().map { GoalStatus(it, entries, schedule, today) }).active
                            if (choices.isEmpty()) {
                                Toast.makeText(this@GoalWidgetSetupActivity, R.string.widget_setup_goal_first, Toast.LENGTH_LONG).show()
                                finish()
                            } else value = Setup(glanceId, initial, quiet, choices)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) {
                            Toast.makeText(this@GoalWidgetSetupActivity, R.string.widget_setup_failed, Toast.LENGTH_LONG).show()
                            finish()
                        }
                    }
                    setup?.let { data ->
                        GoalWidgetSetup(data.choices, data.initial, data.quiet, onClose = ::finish, onSave = { goalId ->
                            lifecycleScope.launch {
                                updateAppWidgetState(this@GoalWidgetSetupActivity, data.glanceId) { prefs -> prefs[GoalIdKey] = goalId }
                                GoalWidget().update(this@GoalWidgetSetupActivity, data.glanceId)
                                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                                finish()
                            }
                        })
                    }
                }
            }
        }
    }
}
