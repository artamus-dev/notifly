package ph.notifly.android.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import ph.notifly.android.CaptureActionActivity
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import java.security.MessageDigest

internal data class CaptureAction(val kind: String, val captureId: Long, val token: String?, val nonce: String?)
/** Main-thread handoff from the private gateway to the activity that will request unlock. */
internal object PendingCaptureAction {
    var staged: CaptureAction? = null
    fun take(): CaptureAction? = staged.also { staged = null }
}

internal object CaptureNotifications {
    private const val TAG = "captured_transaction"
    private const val PRIVACY_LEVEL = "ph.notifly.capture.privacy"
    private fun privacyLevel(hidden: Boolean, pin: Boolean) = when {
        hidden -> 2
        pin -> 1
        else -> 0
    }

    internal fun needsRedaction(notification: Notification, hidden: Boolean, pin: Boolean): Boolean =
        notification.extras.getInt(PRIVACY_LEVEL, 0) < privacyLevel(hidden, pin)

    private val nonceLock = Any()
    private val privacyLock = Mutex()
    suspend fun reconcilePrivacy(block: () -> Unit) = privacyLock.withLock { block() }
    private fun nonceStore(context: Context) =
        context.getSharedPreferences(ph.notifly.data.local.AppBackup.CAPTURE_ACTION_GENERATIONS, Context.MODE_PRIVATE)
    private fun nonce(context: Context, id: Long) = nonceStore(context).getString(id.toString(), null)
    internal fun invalidate(context: Context, id: Long, expected: String?) = synchronized(nonceLock) {
        if (expected != null && nonce(context, id) == expected) nonceStore(context).edit().remove(id.toString()).remove("$id:digest").commit() else false
    }
    internal fun invalidateAll(context: Context) = synchronized(nonceLock) {
        nonceStore(context).edit().clear().commit()
    }
    internal fun nextNonce(context: Context, id: Long): String = synchronized(nonceLock) {
        java.util.UUID.randomUUID().toString().also { nonceStore(context).edit().putString(id.toString(), it).remove("$id:digest").commit() }
    }
    private val koin get() = GlobalContext.get()
    private val preferences get() = koin.get<AppPreferences>()
    private val transactions get() = koin.get<TransactionRepository>()
    private val ledger get() = koin.get<LedgerRepository>()
    private val apps get() = koin.get<AllowListRepository>()

    private fun token(row: Transaction): String = MessageDigest.getInstance("SHA-256")
        .digest(row.toString().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    suspend fun retireChangedUndo(context: Context) = privacyLock.withLock {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.tag?.startsWith(TAG) == true }.forEach { notification ->
            val id = notification.tag?.removePrefix(TAG)?.toLongOrNull() ?: return@forEach
            if (nonce(context, id) == null) {
                manager.cancel(notification.tag, notification.id)
                return@forEach
            }
            val expected = nonceStore(context).getString("$id:digest", null) ?: return@forEach
            val current = transactions.captureActionCurrent(id)
            if (current == null || token(current) != expected) {
                invalidate(context, id, nonce(context, id))
                manager.cancel(notification.tag, notification.id)
            }
        }
    }

    /** Replace pending private content in place when a person enables Hide amounts or the app lock. */
    suspend fun redactActive(context: Context, hidden: Boolean, pin: Boolean) = privacyLock.withLock {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId == NotificationChannelType.CAPTURED.id }.forEach { active ->
            if (!needsRedaction(active.notification, hidden, pin)) return@forEach
            val id = active.tag?.removePrefix(TAG)?.toLongOrNull() ?: return@forEach
            val expected = nonceStore(context).getString("$id:digest", null)
            if (expected != null && !hidden) {
                val confirmed = transactions.captureActionCurrent(id)
                if (confirmed != null && token(confirmed) == expected) {
                    val generation = nextNonce(context, id)
                    manager.notify(active.tag, active.id, render(context, id, confirmed, false, true, null, true, generation))
                    return@forEach
                }
            }
            if (expected != null || nonce(context, id) == null) {
                invalidate(context, id, nonce(context, id))
                manager.cancel(active.tag, active.id)
            } else {
                val generation = nextNonce(context, id)
                manager.notify(active.tag, active.id, render(context, id, null, true, true, null, false, generation))
            }
        }
    }

    private suspend fun trusted(row: Transaction): Boolean = row.sourceApp?.let { source ->
        ph.notifly.data.catalog.trustedFinancePackage(source) &&
            apps.observeAll().first().any { it.packageName == source && it.listening && it.finance }
    } == true

    suspend fun post(context: Context, captureId: Long) = privacyLock.withLock { postLocked(context, captureId) }

    private suspend fun postLocked(context: Context, captureId: Long) {
        val settings = preferences.notificationSettings.first()
        if (!settings.captureActions) return
        val candidate = transactions.captureActionCandidate(captureId)?.takeIf { trusted(it) }
        val draft = ledger.observeDrafts().first().firstOrNull { it.captureId == captureId }
        val current = transactions.captureActionCurrent(captureId)
        if (draft == null && current?.status !in setOf(ph.notifly.domain.model.TransactionStatus.NEEDS_REVIEW, ph.notifly.domain.model.TransactionStatus.DUPLICATE)) return
        val actionable = candidate != null && !preferences.hideAmounts.first()
        showLocked(context, captureId, if (actionable) candidate else null, false)
    }

    private fun intent(context: Context, captureId: Long, kind: String, nonce: String, token: String? = null): PendingIntent {
        val i = Intent(context, CaptureActionActivity::class.java)
            .setData(Uri.parse("notifly://capture/$captureId/$kind/$nonce"))
            .putExtra("captureId", captureId).putExtra("kind", kind).putExtra("token", token).putExtra("nonce", nonce)
        return PendingIntent.getActivity(context, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private suspend fun showLocked(context: Context, captureId: Long, candidate: Transaction?, undo: Boolean) {
        if (!preferences.notificationSettings.first().captureActions) return
        val hidden = preferences.hideAmounts.first()
        createNotificationChannels(context)
        if (!notificationChannelEnabled(context, NotificationChannelType.CAPTURED)) return
        val generation = nextNonce(context, captureId)
        val sourceLabel = candidate?.sourceApp?.let { source -> apps.observeAll().first().find { it.packageName == source }?.label }
        val notification = render(context, captureId, candidate, hidden, preferences.pinSet.first(), sourceLabel, undo, generation)
        context.getSystemService(NotificationManager::class.java).notify(TAG + captureId, 0, notification)
    }

    internal fun render(context: Context, captureId: Long, candidate: Transaction?, hidden: Boolean,
                        pin: Boolean, sourceLabel: String?, undo: Boolean, generation: String): Notification {
        val row = candidate.takeUnless { hidden }
        val open = intent(context, captureId, "review", generation)
        val dismissed = PendingIntent.getBroadcast(context, 0, Intent(context, CaptureDismissReceiver::class.java)
            .setData(Uri.parse("notifly://capture/$captureId/dismiss/$generation"))
            .putExtra("captureId", captureId).putExtra("nonce", generation), PendingIntent.FLAG_IMMUTABLE)
        val public = Notification.Builder(context, NotificationChannelType.CAPTURED.id)
            .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(context.getString(R.string.notification_public_update)).build()
        val captureTime = row?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it.occurredAt.toEpochMilliseconds())) }
        // Title and amount appear only after the capture opt-in and never while the PIN lock is on (see security.md); the lock screen shows publicVersion.
        val builder = Notification.Builder(context, NotificationChannelType.CAPTURED.id)
            .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(if (row != null && !pin) row.title else context.getString(if (undo && row != null) R.string.capture_confirmed_title else R.string.capture_review_title)) // mobsf-ignore: android_kotlin_sensitive_notification
            .setContentText(if (row == null) context.getString(R.string.capture_open_to_review) else if (pin) "${sourceLabel ?: context.getString(R.string.capture_finance_app)} · $captureTime" else context.getString(if (undo) R.string.capture_amount_confirmed else R.string.capture_amount_review, ph.notifly.ui.money(row.amountMinor, row.currency)))
            .addExtras(android.os.Bundle().apply { putInt(PRIVACY_LEVEL, privacyLevel(hidden, pin)) })
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public).setContentIntent(open)
            .setAutoCancel(false).setOnlyAlertOnce(undo).setDeleteIntent(dismissed)
        if (row != null) {
            val digest = token(row)
            if (undo) nonceStore(context).edit().putString("$captureId:digest", digest).commit()
            if (undo) builder.addAction(Notification.Action.Builder(null, context.getString(R.string.action_undo), intent(context, captureId, "undo", generation, digest)).build())
            else {
                builder.addAction(Notification.Action.Builder(null, context.getString(R.string.capture_action_confirm), intent(context, captureId, "confirm", generation, digest)).build())
                builder.addAction(Notification.Action.Builder(null, context.getString(R.string.capture_action_edit), intent(context, captureId, "edit", generation, digest)).build())
            }
        } else builder.addAction(Notification.Action.Builder(null, context.getString(R.string.capture_action_open_review), open).build())
        return builder.build()
    }

    suspend fun handle(context: Context, action: CaptureAction): Pair<String?, String?> {
        return privacyLock.withLock {
            if (action.nonce == null || nonce(context, action.captureId) != action.nonce) return@withLock null to null
            if (!preferences.notificationSettings.first().captureActions) return@withLock null to null
            if (action.kind == "review") return@withLock "transactions?filter=review" to null
            if (preferences.hideAmounts.first()) return@withLock "transactions?filter=review" to null
            val current = if (action.kind == "undo") transactions.captureActionCurrent(action.captureId)
                else transactions.captureActionCandidate(action.captureId)
            if (current == null || token(current) != action.token || (action.kind != "undo" && !trusted(current)))
                return@withLock "transactions?filter=review" to context.getString(R.string.capture_changed)
            when (action.kind) {
                "edit" -> "edit/${current.id}" to null
                "confirm" -> {
                    if (!invalidate(context, action.captureId, action.nonce)) return@withLock null to null
                    withContext(NonCancellable) {
                        val confirmed = transactions.confirmCapture(current)
                            ?: return@withContext "transactions?filter=review" to context.getString(R.string.capture_changed)
                        showLocked(context, action.captureId, confirmed, true)
                        null to context.getString(R.string.capture_confirmed_message)
                    }
                }
                "undo" -> {
                    if (!invalidate(context, action.captureId, action.nonce)) return@withLock null to null
                    withContext(NonCancellable) {
                        if (!transactions.undoCapture(current))
                            return@withContext "transactions?filter=review" to context.getString(R.string.capture_changed)
                        postLocked(context, action.captureId)
                        null to context.getString(R.string.capture_undone)
                    }
                }
                else -> null to null
            }
        }
    }

}

internal class CaptureDismissReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CaptureNotifications.invalidate(context, intent.getLongExtra("captureId", 0), intent.getStringExtra("nonce"))
    }
}
