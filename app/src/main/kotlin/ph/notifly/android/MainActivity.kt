package ph.notifly.android

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.animation.ValueAnimator
import android.view.ViewTreeObserver
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.receiveAsFlow
import org.koin.android.ext.android.inject
import ph.notifly.android.service.BillReminderService
import ph.notifly.android.service.NotificationCaptureService
import ph.notifly.android.service.CaptureNotifications
import ph.notifly.android.service.PendingCaptureAction
import ph.notifly.domain.source.TransactionSource
import ph.notifly.ui.NotiflyApp
import ph.notifly.ui.LaunchAnimationState
import ph.notifly.ui.toDebtReviewDraft
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import androidx.savedstate.read
import androidx.savedstate.write


data class PendingImageShare(val uri: android.net.Uri, val sender: String?, val restored: Boolean = false)

class LaunchViewModel(private val savedState: androidx.lifecycle.SavedStateHandle) : ViewModel() {
    internal val captureAction = mutableStateOf<ph.notifly.android.service.CaptureAction?>(null)
    val loanDraft = savedState.getStateFlow<androidx.savedstate.SavedState?>("shared-loan", null)
    /** Saved, because a route can wait behind the app lock while the activity is recreated. */
    val launchRoute = savedState.getStateFlow<String?>("launch-route", null)
    fun openRoute(route: String) { savedState["launch-route"] = route }
    fun clearRoute(route: String) { if (launchRoute.value == route) savedState["launch-route"] = null }
    fun stageLoanDraft(draft: androidx.savedstate.SavedState): String {
        val token = java.util.UUID.randomUUID().toString()
        draft.write { putString("loanToken", token) }
        savedState["shared-loan"] = draft
        return token
    }
    fun clearLoanDraft(token: String) {
        if (loanDraft.value?.read { getStringOrNull("loanToken") } == token) savedState["shared-loan"] = null
    }
    val pendingShare = mutableStateOf<PendingImageShare?>(
        savedState.get<String>("shared-image-uri")?.let { uri ->
            PendingImageShare(android.net.Uri.parse(uri), savedState["shared-image-sender"], restored = true)
        },
    )
    val importing = mutableStateOf(false)
    fun offerShare(request: PendingImageShare): Boolean {
        if (pendingShare.value != null || importing.value) return false
        pendingShare.value = request
        savedState["shared-image-uri"] = request.uri.toString()
        savedState["shared-image-sender"] = request.sender
        return true
    }
    fun clearPendingShare() {
        pendingShare.value = null
        savedState.remove<String>("shared-image-uri")
        savedState.remove<String>("shared-image-sender")
    }
    fun approveShare(unlocked: Boolean): PendingImageShare? {
        if (!unlocked || importing.value) return null
        val request = pendingShare.value ?: return null
        clearPendingShare()
        importing.value = true
        return request
    }
    val animation = LaunchAnimationState()
    /** Shared-image imports run here so rotation neither cancels nor repeats them: (route or null, message). */
    val shareResults = kotlinx.coroutines.channels.Channel<Pair<String?, String>>(kotlinx.coroutines.channels.Channel.BUFFERED)
}

class MainActivity : FragmentActivity() {
    private val source: TransactionSource by inject()
    private val installedApps: ph.notifly.data.local.InstalledApps by inject()
    private val appCatalog: ph.notifly.domain.repository.AppCatalogRepository by inject()
    private val sharedImages: ph.notifly.domain.source.SharedImageSource by inject()
    private val accurateOcr: ph.notifly.data.share.AccurateOcrModel by inject()
    private val preferences: ph.notifly.data.local.AppPreferences by inject()
    private val available = mutableStateOf(false)
    private val batteryExempt = mutableStateOf(false)
    private val biometricAvailable = mutableStateOf(false)
    private val animationsEnabled = mutableStateOf(true)
    private val nativeSplashReleased = mutableStateOf(false)
    private var ready = false
    private var demoActive by mutableStateOf(false)
    private var contentUnlocked by mutableStateOf(false)
    private val launchModel by lazy { ViewModelProvider(this)[LaunchViewModel::class.java] }
    private var preDraw: ViewTreeObserver.OnPreDrawListener? = null
    private val notificationsAllowed = mutableStateOf(true)
    /** Messages shown in the app's snackbar; buffered until the UI is there to show them. */
    private val messages = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)
    private val messageFlow = messages.receiveAsFlow()
    private val notificationPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        notificationsAllowed.value = it
    }
    private fun refreshNotificationsAllowed() {
        notificationsAllowed.value = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    /**
     * Prompts for strong biometrics, calling [onSuccess] only after authentication succeeds.
     * Cancellation and unsuccessful authentication do not invoke the callback.
     */
    private fun authenticate(onSuccess: () -> Unit) {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.unlock_title))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText(getString(R.string.unlock_use_pin))
            .build()
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        }).authenticate(info)
    }
    /** Opens Notifly's own listener toggle on API 30+, else the list of apps. */
    private fun openNotificationAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, NotificationCaptureService::class.java).flattenToString()))
                return
            } catch (_: ActivityNotFoundException) {}
        }
        openSystemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    /** Shows the system "allow Notifly to run in the background" dialog, or the battery settings list if it is missing. */
    @android.annotation.SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            openSystemSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }
    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }
    private fun openSystemSettings(action: String) {
        try { startActivity(Intent(action)) }
        catch (_: ActivityNotFoundException) {
            messages.trySend(getString(R.string.no_settings_screen))
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        if (resources.configuration.smallestScreenWidthDp < 600) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PendingCaptureAction.take()?.let { launchModel.captureAction.value = it }
        window.protectFinancialData()
        // Keep the task rooted in the enabled activity. Disabling the alias used to launch a
        // task otherwise makes Android finish that task even with DONT_KILL_APP.
        val activity = ComponentName(this, MainActivity::class.java)
        if (intent.component != activity) {
            if (isTaskRoot) {
                val existing = getSystemService(android.app.ActivityManager::class.java).appTasks.firstOrNull {
                    it.taskInfo?.baseIntent?.component == activity
                }
                if (existing != null) existing.moveToFront()
                else startActivity(Intent(intent).setComponent(activity).setFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                ))
                // A separate task is necessary: CLEAR_TASK retains the old alias's task identity.
                finishAndRemoveTask()
            } else {
                startActivity(Intent(intent).setComponent(activity).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ))
                finish()
            }
            return
        }
        protectFinancialDataFollowingLock(preferences)
        val launch = launchModel.animation
        (application as NotiflyApplication).reconcileLauncherIcon()
        // A share into a running process gets no system splash, so its exit listener would never fire.
        nativeSplashReleased.value = lastNonConfigurationInstance != null || intent.action == Intent.ACTION_SEND
        // Process restoration is a fresh launch; only an in-process configuration change retains completion.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splash ->
                splash.remove()
                nativeSplashReleased.value = true
            }
        }
        val content = findViewById<android.view.View>(android.R.id.content)
        preDraw = ViewTreeObserver.OnPreDrawListener {
            if (ready) {
                preDraw?.let { content.viewTreeObserver.removeOnPreDrawListener(it) }
                preDraw = null
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) nativeSplashReleased.value = true
                // The system relaunches a visible activity whose process died (e.g. a package update) without a splash,
                // so the exit listener never fires and LaunchSplash would cover the app forever.
                // ponytail: fixed delay; if a real splash outlasts it, the mark starts tracing underneath the splash.
                else content.postDelayed({ nativeSplashReleased.value = true }, 1000)
            }
            ready
        }.also { content.viewTreeObserver.addOnPreDrawListener(it) }
        if (savedInstanceState == null) {
            // Reopening from Recents redelivers the old intent; its route was already handled.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
                safeLaunchRoute(intent.getStringExtra(EXTRA_ROUTE))?.let(launchModel::openRoute)
            importSharedImage(intent)
            if (intent.getBooleanExtra(ph.notifly.data.local.AppBackup.EXTRA_RESTORE_FAILED, false))
                messages.trySend(getString(R.string.restore_failed))
        }
        refreshNotificationsAllowed()
        // Started only, so a result arriving mid-rotation waits in the channel for the new activity.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                launchModel.shareResults.receiveAsFlow().collect { (route, message) ->
                    if (route != null) launchModel.openRoute(route)
                    messages.trySend(message)
                }
            }
        }

        setContent {
            val captureAction = launchModel.captureAction.value
            androidx.compose.runtime.LaunchedEffect(contentUnlocked, demoActive, captureAction) {
                if (demoActive && captureAction != null) {
                    launchModel.captureAction.value = null
                    messages.trySend(getString(R.string.demo_review_capture))
                    return@LaunchedEffect
                }
                if (contentUnlocked && !demoActive && captureAction != null) {
                    val (route, message) = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            CaptureNotifications.handle(this@MainActivity, captureAction)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        "transactions?filter=review" to getString(R.string.capture_check_failed)
                    }
                    if (route != null) launchModel.openRoute(route)
                    if (message != null) messages.trySend(message)
                    if (launchModel.captureAction.value == captureAction) launchModel.captureAction.value = null
                }
            }
            NotiflyApp(
                permissionAvailable = available.value,
                requestPermission = ::openNotificationAccess,
                batteryExempt = batteryExempt.value,
                requestBatteryExemption = ::requestBatteryExemption,
                versionName = BuildConfig.VERSION_NAME,
                isDebugBuild = BuildConfig.DEBUG,
                crashReportingAvailable = BuildConfig.SENTRY_DSN.isNotBlank(),
                accurateOcr = accurateOcr,
                biometricAvailable = biometricAvailable.value,
                authenticateBiometric = ::authenticate,
                launchAnimation = launch,
                startLaunchAnimation = nativeSplashReleased.value,
                animationsEnabled = animationsEnabled.value,
                onReady = { ready = true },
                shouldLockOnStop = { !isChangingConfigurations },
                notificationsAllowed = notificationsAllowed.value,
                requestNotifications = ::requestNotifications,
                sendTestReminder = { if (!BillReminderService.sendTestReminder(this)) requestNotifications() },
                sharedLoanDraft = launchModel.loanDraft.collectAsState().value,
                onSharedLoanConsumed = launchModel::clearLoanDraft,
                launchRoute = launchModel.launchRoute.collectAsState().value,
                onLaunchRouteHandled = launchModel::clearRoute,
                messages = messageFlow,
                contentOverlay = {
            val pending = launchModel.pendingShare.value
            if (pending != null && contentUnlocked && !demoActive) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = launchModel::clearPendingShare,
                    title = { androidx.compose.material3.Text(stringResource(R.string.share_title)) },
                    text = { ph.notifly.ui.ProtectSensitiveWindow(); androidx.compose.material3.Text(stringResource(R.string.share_body)) },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = {
                        launchModel.approveShare(contentUnlocked)?.let(::processSharedImage)
                    }) { androidx.compose.material3.Text(stringResource(R.string.share_import)) } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = launchModel::clearPendingShare) { androidx.compose.material3.Text(stringResource(R.string.share_cancel)) } },
                )
            }
                },
                onDemoChanged = { demoActive = it },
                onUnlockedChanged = { contentUnlocked = it },
                onDarkChanged = { dark -> WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } },
            )

        }
    }
    override fun onStop() {
        if (!isChangingConfigurations) launchModel.captureAction.value = null
        contentUnlocked = false
        super.onStop()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launchModel.captureAction.value = PendingCaptureAction.take()
        setIntent(intent) // getReferrer() reads the current intent.
        safeLaunchRoute(intent.getStringExtra(EXTRA_ROUTE))?.let(launchModel::openRoute)
        importSharedImage(intent)
    }
    /** Accept only one request; no provider access or OCR occurs until the unlocked user confirms. */
    private fun importSharedImage(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val uri = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java) ?: return
        intent.removeExtra(Intent.EXTRA_STREAM)
        if (demoActive) { messages.trySend(getString(R.string.share_demo)); return }
        if (uri.scheme != "content") { messages.trySend(getString(R.string.share_content_only)); return }
        if (launchModel.pendingShare.value != null || launchModel.importing.value) return
        val sender = referrer?.takeIf { it.scheme == "android-app" }?.host
        launchModel.offerShare(PendingImageShare(uri, sender))
    }
    private fun processSharedImage(pending: PendingImageShare) {
        val images = sharedImages
        val results = launchModel.shareResults
        // Not the activity, which the import outlives across rotation.
        val strings = applicationContext
        messages.trySend(getString(R.string.share_reading))
        launchModel.viewModelScope.launch {
            val result = try {
                when (val result = images.import(pending.uri.toString(), pending.sender)) {
                    is ph.notifly.domain.source.SharedImageResult.Loan -> {
                        val token = launchModel.stageLoanDraft(result.draft.toDebtReviewDraft(result.paidPaymentDrafts, result.imageHandle.orEmpty()))
                        val message = when (result.paidPaymentDrafts) {
                            0 -> strings.getString(R.string.share_loan)
                            1 -> strings.getString(R.string.share_loan_one_draft)
                            else -> strings.getString(R.string.share_loan_drafts, result.paidPaymentDrafts)
                        }
                        "debt-review/$token" to message
                    }
                    is ph.notifly.domain.source.SharedImageResult.Drafted -> if (result.needsAccount) "account-review" to strings.getString(R.string.share_draft_account)
                        else "transactions?filter=review" to strings.getString(R.string.share_draft_review)
                    is ph.notifly.domain.source.SharedImageResult.Unrecognized -> "log" to strings.getString(R.string.share_nothing_found)
                    is ph.notifly.domain.source.SharedImageResult.Rejected -> null to if (pending.restored && result.message == "Couldn't open that image.")
                        strings.getString(R.string.share_expired) else result.message
                }
            } catch (e: kotlinx.coroutines.CancellationException) { launchModel.importing.value = false; throw e }
            catch (_: SecurityException) { null to strings.getString(R.string.share_expired) }
            catch (_: java.io.FileNotFoundException) { null to strings.getString(R.string.share_expired) }
            catch (_: Exception) { null to strings.getString(R.string.share_failed) }
            try { results.send(result) } finally { launchModel.importing.value = false }
        }
    }
    private fun tryRebindNotificationListener() {
        if (!available.value || source.connection.value == "Connected") return
        val component = ComponentName(this, NotificationCaptureService::class.java)
        runCatching {
            packageManager.setComponentEnabledSetting(
                component,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            packageManager.setComponentEnabledSetting(
                component,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        runCatching {
            NotificationListenerService.requestRebind(component)
        }
    }
    override fun onResume() {
        super.onResume()
        animationsEnabled.value = ValueAnimator.areAnimatorsEnabled()
        refreshNotificationsAllowed()
        available.value = source.isAvailable()
        ph.notifly.android.service.runBillReminderCheck(this)
        batteryExempt.value = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        biometricAvailable.value = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        tryRebindNotificationListener()
        lifecycleScope.launch {
            try { installedApps.refresh() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { messages.trySend(getString(R.string.apps_refresh_failed)) }
        }
        lifecycleScope.launch {
            try { appCatalog.refresh() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }
    override fun onDestroy() {
        preDraw?.let { findViewById<android.view.View>(android.R.id.content).viewTreeObserver.removeOnPreDrawListener(it) }
        preDraw = null
        super.onDestroy()
    }
    companion object { const val EXTRA_ROUTE = "route" }
}
