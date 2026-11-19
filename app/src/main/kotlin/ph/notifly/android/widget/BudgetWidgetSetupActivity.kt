package ph.notifly.android.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.koin.android.ext.android.inject
import ph.notifly.android.protectFinancialDataFollowingLock
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.BudgetWidgetConfig
import ph.notifly.ui.BudgetWidgetSetup
import ph.notifly.ui.observePersonalSpending
import ph.notifly.ui.budgetProgress
import ph.notifly.ui.rememberSensitiveAction
import ph.notifly.ui.theme.NotiflyTheme

/** Launcher configuration uses the same fresh PIN gate as exports before reading financial settings. */
class BudgetWidgetSetupActivity : ComponentActivity() {
    private val preferences: AppPreferences by inject()
    private val ledger: LedgerRepository by inject()
    private var authorized by mutableStateOf(false)
    private val debts: DebtRepository by inject()
    private val transactions: TransactionRepository by inject()
    private data class Setup(val config: BudgetWidgetConfig?, val pay: PaySchedule?, val cap: Long?, val quiet: Boolean,
        val budgetPeriod: BudgetPeriod, val effectiveCap: Long?)

    override fun onStop() {
        if (!isChangingConfigurations) authorized = false
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        protectFinancialDataFollowingLock(preferences)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        lifecycleScope.launch {
            val manager = GlanceAppWidgetManager(this@BudgetWidgetSetupActivity)
            if (widgetId !in manager.getGlanceIds(BudgetWidget::class.java).map { manager.getAppWidgetId(it) }) { finish(); return@launch }
            val glanceId = manager.getGlanceIdBy(widgetId)
            val appearance = preferences.appearance.first()
            setContent {
                NotiflyTheme(appearance.palette, appearance.themeMode) {
                    val authorize = rememberSensitiveAction(onCancel = ::finish)
                    LaunchedEffect(authorized) { if (!authorized) authorize { authorized = true } }
                    if (authorized) {
                        val setup by produceState<Setup?>(null) {
                            try {
                                val financial = ledger.observeFinancialConfiguration().first()
                                val pay = preferences.paySchedule.first()
                                val disbursements = debts.observeDebts().first().mapNotNull { it.disbursementTransactionId }.toSet()
                                val rows = transactions.observePersonalSpending(debts).first().filter { it.status == TransactionStatus.NEEDS_REVIEW || it.id !in disbursements }
                                val effectiveCap = budgetProgress(rows, ledger.observeCategories().first(), ledger.observeBudgetGroups().first(),
                                    financial, pay, today(), TimeZone.currentSystemDefault()).cap?.effectiveMinor
                                value = Setup(getAppWidgetState(this@BudgetWidgetSetupActivity, EncryptedWidgetState, glanceId).budgetConfig(),
                                    pay, financial.monthlyCapMinor, preferences.hideAmounts.first(), financial.period, effectiveCap)
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) {
                                Toast.makeText(this@BudgetWidgetSetupActivity, "Couldn't load widget settings. Try setting up the widget again.", Toast.LENGTH_LONG).show()
                                finish()
                            }
                        }
                        setup?.let { data ->
                            BudgetWidgetSetup(data.config, data.pay, data.cap, data.quiet, budgetPeriod = data.budgetPeriod,
                                effectiveCapMinor = data.effectiveCap, onClose = ::finish, onSave = { config ->
                                if (authorized) lifecycleScope.launch {
                                    updateAppWidgetState(this@BudgetWidgetSetupActivity, EncryptedWidgetState, glanceId) { current ->
                                        current.toMutablePreferences().apply {
                                            this[BudgetCadenceKey] = config.cadence.name
                                            this[BudgetAnchorKey] = config.anchor.toEpochDays()
                                            this[BudgetLimitKey] = config.limitMinor
                                            this[BudgetFollowKey] = config.followBudgets
                                        }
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
    }
}
