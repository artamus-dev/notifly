package ph.notifly.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.datetime.LocalDate
import okio.IOException
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.withValidExceptions
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.NotificationSettings
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.ScheduledBackup
import ph.notifly.domain.model.ScheduledBackupIssue
import ph.notifly.domain.model.WeekendRule
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

sealed interface PinResult {
    data object Ok : PinResult
    data object Wrong : PinResult
    data class LockedFor(val seconds: Long) : PinResult
    /** Lock settings could not be read; the caller must stay locked and offer a retry. */
    data object Unavailable : PinResult
}

/** [Unreadable] covers a failed read and a half-written or undecodable PIN; neither may unlock the app. */
enum class PinState { None, Set, Unreadable }

private const val MAX_PIN_FAILURES = 5
private val PIN_LOCKOUT = 30.seconds
/** Doubling stops at 2^7 x 30 s = 64 min. */
private const val MAX_LOCKOUT_DOUBLINGS = 7
private const val CATEGORY_BUDGET_PREFIX = "category_budget_minor:"
private const val ACCOUNT_BALANCE_PREFIX = "account_balance:"

/** A balance the user typed in for a finance app; transactions after [setAt] are applied on top of it. */
data class ManualBalance(val minor: Long, val setAt: Instant)

data class Appearance(val palette: NotiflyPalette = NotiflyPalette.Ube, val themeMode: ThemeMode = ThemeMode.SYSTEM)

/** Reusable, explicitly saved fields for the manual transaction editor. */
data class ManualEntryFavorite(
    val id: String,
    val name: String,
    val title: String,
    val amountMinor: Long,
    val type: TransactionType,
    val category: String,
    val categoryId: Long?,
    val accountId: Long?,
    val toAccountId: Long?,
)

/** Recent manual entry values only; dates, capture identity, settlement links and raw text are excluded. */
data class RecentManualEntry(
    val title: String,
    val amountMinor: Long,
    val type: TransactionType,
    val category: String,
    val categoryId: Long?,
    val accountId: Long?,
    val toAccountId: Long?,
)

/**
 * A named Transactions search. [date] is `""`, `preset:KEY` (resolved against today when reopened) or `range:START..END`.
 * Choices are stored as typed: a deleted account or unused category stays listed so reopening never broadens the view.
 */
data class SavedLedgerView(
    val id: String,
    val name: String,
    val needsReview: Boolean = false,
    val types: Set<TransactionType> = emptySet(),
    val accountIds: Set<Long> = emptySet(),
    val categories: Set<String> = emptySet(),
    val sourceApps: Set<String?> = emptySet(),
    val date: String = "",
    val query: String = "",
    /** Tags by ID, so renaming a tag keeps the view. */
    val tagIds: Set<Long> = emptySet(),
)

const val MAX_SAVED_VIEWS = 20
const val MAX_SAVED_VIEW_NAME = 40

private const val NO_APP = "~"
/** An empty choice would vanish between separators; neither sentinel is in the Base64 alphabet. */
private const val EMPTY_CHOICE = "!"
private fun String.choiceEncoded() = if (isEmpty()) EMPTY_CHOICE else entryEncoded()
private fun decodeChoice(token: String) = if (token == EMPTY_CHOICE) "" else decodeEntryString(token)!!
private fun String.entryEncoded() = Base64.encode(encodeToByteArray())
private fun decodeEntryString(value: String) = runCatching { Base64.decode(value).decodeToString() }.getOrNull()
private fun ManualEntryFavorite.encode() = listOf(id, name.entryEncoded(), title.entryEncoded(), amountMinor.toString(),
    type.name, category.entryEncoded(), categoryId?.toString().orEmpty(), accountId?.toString().orEmpty(), toAccountId?.toString().orEmpty()).joinToString(":")
private fun String.decodeFavorite(): ManualEntryFavorite? = runCatching {
    val p = split(':')
    require(p.size == 9)
    ManualEntryFavorite(p[0], decodeEntryString(p[1])!!, decodeEntryString(p[2])!!, p[3].toLong(),
        TransactionType.valueOf(p[4]), decodeEntryString(p[5])!!, p[6].toLongOrNull(), p[7].toLongOrNull(), p[8].toLongOrNull())
}.getOrNull()
private fun RecentManualEntry.encode() = listOf(title.entryEncoded(), amountMinor.toString(), type.name,
    category.entryEncoded(), categoryId?.toString().orEmpty(), accountId?.toString().orEmpty(), toAccountId?.toString().orEmpty()).joinToString(":")
private fun String.decodeRecentEntry(): RecentManualEntry? = runCatching {
    val p = split(':')
    require(p.size == 7)
    RecentManualEntry(decodeEntryString(p[0])!!, p[1].toLong(), TransactionType.valueOf(p[2]),
        decodeEntryString(p[3])!!, p[4].toLongOrNull(), p[5].toLongOrNull(), p[6].toLongOrNull())
}.getOrNull()

private fun SavedLedgerView.encode() = listOf(id, name.entryEncoded(), if (needsReview) "1" else "0",
    types.joinToString(",") { it.name }, accountIds.joinToString(","), categories.joinToString(",") { it.choiceEncoded() },
    sourceApps.joinToString(",") { it?.choiceEncoded() ?: NO_APP }, date.entryEncoded(), query.entryEncoded(), tagIds.joinToString(",")).joinToString(":")
private fun String.decodeSavedView(): SavedLedgerView? = runCatching {
    val p = split(':')
    // Views saved before tags existed have nine fields.
    require((p.size == 9 || p.size == 10) && p[0].isNotEmpty())
    fun list(text: String) = text.split(',').filter(String::isNotEmpty)
    val date = decodeEntryString(p[7])!!
    when {
        date.isEmpty() -> Unit
        date.startsWith("preset:") -> require(date.length > 7)
        date.startsWith("range:") -> date.removePrefix("range:").split("..").let { r ->
            require(r.size == 2 && LocalDate.parse(r[0]) <= LocalDate.parse(r[1]))
        }
        else -> error("Unknown date")
    }
    SavedLedgerView(p[0], decodeEntryString(p[1])!!.trim().also { require(it.isNotEmpty()) }, p[2] == "1",
        list(p[3]).map(TransactionType::valueOf).toSet(), list(p[4]).map(String::toLong).toSet(),
        list(p[5]).map(::decodeChoice).toSet(), list(p[6]).map { if (it == NO_APP) null else decodeChoice(it) }.toSet(),
        date, decodeEntryString(p[8])!!, p.getOrNull(9)?.let(::list).orEmpty().map(String::toLong).toSet())
}.getOrNull()

private fun List<SavedLedgerView>.requireUniqueName(name: String, ownId: String?) {
    require(name.isNotEmpty() && name.length <= MAX_SAVED_VIEW_NAME) { "Name the view in up to $MAX_SAVED_VIEW_NAME characters." }
    require(none { it.id != ownId && it.name.equals(name, ignoreCase = true) }) { "A saved view named “$name” already exists." }
}
/** Shared by stored and demo views so both enforce the same name and size rules. */
fun List<SavedLedgerView>.withSavedView(view: SavedLedgerView): List<SavedLedgerView> {
    val name = view.name.trim()
    requireUniqueName(name, view.id)
    val rest = filterNot { it.id == view.id }
    require(rest.size < MAX_SAVED_VIEWS) { "You can save up to $MAX_SAVED_VIEWS views." }
    return rest + view.copy(name = name)
}
fun List<SavedLedgerView>.withRenamedView(id: String, name: String): List<SavedLedgerView> {
    val trimmed = name.trim()
    require(any { it.id == id }) { "This view no longer exists." }
    requireUniqueName(trimmed, id)
    return map { if (it.id == id) it.copy(name = trimmed) else it }
}

/** `weeks:2:2026-10-05:FRIDAY_BEFORE` or `days:15,31:FRIDAY_BEFORE`; anything else reads back as no schedule. */
internal fun PaySchedule.encode(): String = when (this) {
    is PaySchedule.EveryWeeks -> "weeks:$weeks:$anchor:${weekend.name}"
    is PaySchedule.MonthDays -> "days:${days.joinToString(",")}:${weekend.name}"
}

/**
 * Payday exceptions as `2026-12-25>2026-12-24,…`, kept under their own key so builds without them still read the schedule.
 * A malformed entry is dropped on its own, and the rest must still fit the schedule.
 */
internal fun PaySchedule.encodeExceptions(): String? =
    exceptions.entries.sortedBy { it.key }.joinToString(",") { "${it.key}>${it.value}" }.ifEmpty { null }

internal fun decodePaySchedule(text: String, exceptions: String? = null): PaySchedule? = runCatching {
    val parts = text.split(':')
    val weekend = WeekendRule.valueOf(parts.last())
    val moved = exceptions?.split(',')?.mapNotNull { entry ->
        runCatching { entry.split('>').let { (scheduled, actual) -> LocalDate.parse(scheduled) to LocalDate.parse(actual) } }.getOrNull()
    }?.toMap().orEmpty()
    when (parts.first()) {
        "weeks" -> PaySchedule.EveryWeeks(LocalDate.parse(parts[2]), parts[1].toInt(), weekend, moved)
        "days" -> PaySchedule.MonthDays(parts[1].split(',').map { it.toInt() }, weekend, moved)
        else -> null
    }?.withValidExceptions()
}.getOrNull()

private val PALETTE_KEY = stringPreferencesKey("palette")
private val THEME_MODE_KEY = stringPreferencesKey("theme_mode")

/**
 * Thread-safe in-memory [DataStore] for demo mode so preference edits stay isolated from real settings
 * and are discarded when the demo ends.
 */
internal class InMemoryPreferencesDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = mutex.withLock {
        val next = transform(state.value)
        state.value = next
        next
    }
}

class AppPreferences(private val store: DataStore<Preferences>) {
    companion object {
        /**
         * Creates an isolated in-memory [AppPreferences] for demo mode, optionally seeded with [appearance]
         * so entering demo mode keeps the current palette and theme without mutating persisted settings.
         */
        fun inMemory(appearance: Appearance? = null): AppPreferences {
            val initial = if (appearance == null) emptyPreferences() else mutablePreferencesOf(
                PALETTE_KEY to appearance.palette.name,
                THEME_MODE_KEY to appearance.themeMode.name,
            )
            return AppPreferences(InMemoryPreferencesDataStore(initial))
        }
    }
    private val data = store.data.catch { exception ->
        if (exception is CancellationException) throw exception else if (exception is IOException) emit(emptyPreferences()) else throw exception
    }
    private val manualFavoritesKey = stringPreferencesKey("manual_entry_favorites")
    private val recentManualEntriesKey = stringPreferencesKey("recent_manual_entries")
    private fun readManualFavorites(prefs: Preferences) = prefs[manualFavoritesKey].orEmpty().split('|')
        .mapNotNull(String::decodeFavorite).take(20)
    private fun readRecentManualEntries(prefs: Preferences) = prefs[recentManualEntriesKey].orEmpty().split('|')
        .mapNotNull(String::decodeRecentEntry).take(5)
    val manualEntryFavorites = data.map(::readManualFavorites).distinctUntilChanged()
    val recentManualEntries = data.map(::readRecentManualEntries).distinctUntilChanged()

    suspend fun saveManualEntryFavorite(favorite: ManualEntryFavorite) {
        require(favorite.name.isNotBlank() && favorite.amountMinor > 0)
        store.edit { prefs ->
            val rows = readManualFavorites(prefs).filterNot { it.id == favorite.id }
            require(rows.size < 20) { "You can save up to 20 favorites." }
            prefs[manualFavoritesKey] = (rows + favorite).joinToString("|") { it.encode() }
        }
    }
    suspend fun renameManualEntryFavorite(id: String, name: String) {
        require(name.isNotBlank())
        store.edit { prefs ->
            val rows = readManualFavorites(prefs)
            require(rows.any { it.id == id }) { "This favorite no longer exists." }
            prefs[manualFavoritesKey] = rows.map { if (it.id == id) it.copy(name = name.trim()) else it }
                .joinToString("|") { it.encode() }
        }
    }
    suspend fun deleteManualEntryFavorite(id: String) {
        store.edit { prefs -> prefs[manualFavoritesKey] = readManualFavorites(prefs).filterNot { it.id == id }.joinToString("|") { it.encode() } }
    }
    suspend fun rememberManualEntry(entry: RecentManualEntry) {
        if (entry.amountMinor <= 0) return
        store.edit { prefs ->
            val rows = readRecentManualEntries(prefs).filterNot {
                it.title == entry.title && it.amountMinor == entry.amountMinor && it.type == entry.type &&
                    it.category == entry.category && it.categoryId == entry.categoryId &&
                    it.accountId == entry.accountId && it.toAccountId == entry.toAccountId
            }
            prefs[recentManualEntriesKey] = (listOf(entry) + rows).take(5).joinToString("|") { it.encode() }
        }
    }
    private val savedViewsKey = stringPreferencesKey("saved_ledger_views")
    private fun readSavedViews(prefs: Preferences) = prefs[savedViewsKey].orEmpty().split('|')
        .mapNotNull(String::decodeSavedView)
    val savedLedgerViews = data.map(::readSavedViews).distinctUntilChanged()
    /** Rows this version cannot read (for example from a newer app) are written back untouched. */
    private suspend fun editSavedViews(change: (List<SavedLedgerView>) -> List<SavedLedgerView>) {
        store.edit { prefs ->
            val unreadable = prefs[savedViewsKey].orEmpty().split('|').filter { it.isNotEmpty() && it.decodeSavedView() == null }
            prefs[savedViewsKey] = (change(readSavedViews(prefs)).map { it.encode() } + unreadable).joinToString("|")
        }
    }
    suspend fun saveLedgerView(view: SavedLedgerView) = editSavedViews { it.withSavedView(view) }
    suspend fun renameLedgerView(id: String, name: String) = editSavedViews { it.withRenamedView(id, name) }
    suspend fun deleteLedgerView(id: String) = editSavedViews { rows -> rows.filterNot { it.id == id } }
    private val categoryChoicePrefix = "category_choice_count:"
    val categoryChoices = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) ->
            key.name.removePrefix(categoryChoicePrefix).toLongOrNull()
                ?.takeIf { key.name.startsWith(categoryChoicePrefix) && it > 0 }
                ?.let { id -> (value as? Long)?.takeIf { it > 0 }?.let { id to it } }
        }.toMap()
    }.distinctUntilChanged()

    /** Called only after a committed explicit choice. Counters stay local and out of backups. */
    suspend fun rememberCategoryChoice(id: Long) {
        if (id <= 0) return
        store.edit { prefs ->
            val key = longPreferencesKey("$categoryChoicePrefix$id")
            val count = prefs[key] ?: 0L
            prefs[key] = if (count == Long.MAX_VALUE) count else count + 1
        }
    }

    private val recentSearchesKey = stringPreferencesKey("recent_transaction_searches")
    private fun readSearches(prefs: Preferences): List<String> = prefs[recentSearchesKey]?.split(',')?.mapNotNull {
        runCatching { Base64.decode(it).decodeToString() }.getOrNull()?.takeIf(String::isNotBlank)
    }.orEmpty()
    suspend fun rememberSearch(query: String) {
        val term = query.trim()
        if (term.isEmpty()) return
        store.edit { prefs ->
            val searches = (listOf(term) + readSearches(prefs).filterNot { it.equals(term, ignoreCase = true) }).take(10)
            prefs[recentSearchesKey] = searches.joinToString(",") { Base64.encode(it.encodeToByteArray()) }
        }
    }
    suspend fun clearRecentSearch(query: String? = null) {
        store.edit { prefs ->
            if (query == null) prefs.remove(recentSearchesKey)
            else prefs[recentSearchesKey] = readSearches(prefs).filterNot { it == query }
                .joinToString(",") { Base64.encode(it.encodeToByteArray()) }
        }
    }
    private val paletteKey = PALETTE_KEY
    private val themeModeKey = THEME_MODE_KEY
    private val onboardingKey = booleanPreferencesKey("onboarding_complete")
    private val hideAmountsKey = booleanPreferencesKey("hide_amounts")
    private val hideRewardsKey = booleanPreferencesKey("hide_rewards")
    private val homeAccountOrderKey = stringPreferencesKey("home_account_order")
    private val retentionKey =booleanPreferencesKey("keep_raw_text")
    private val crashReportingKey = booleanPreferencesKey("crash_reporting")
    private val accurateOcrKey = booleanPreferencesKey("accurate_ocr")
    private val usageStatisticsKey = booleanPreferencesKey("usage_statistics")
    private val pinHashKey = stringPreferencesKey("pin_hash")
    private val pinSaltKey = stringPreferencesKey("pin_salt")
    private val biometricKey = booleanPreferencesKey("biometric_unlock")
    private val pinFailuresKey = intPreferencesKey("pin_failures")
    private val pinLockedUntilKey = longPreferencesKey("pin_locked_until")
    private val pinLockoutsKey = intPreferencesKey("pin_lockouts")
    private val monthlyBudgetKey = longPreferencesKey("monthly_budget_minor")
    private val billReminderDaysKey = intPreferencesKey("bill_reminder_days")
    private val billPromptDismissedKey = booleanPreferencesKey("bill_reminder_prompt_dismissed")
    private val reviewRemindersKey = booleanPreferencesKey("review_reminders")
    private val goalRemindersKey = booleanPreferencesKey("goal_reminders")
    private val logExpiryRemindersKey = booleanPreferencesKey("log_expiry_reminders")
    private val logRetentionDaysKey = intPreferencesKey("log_retention_days")
    private val logExpirySentKey = stringPreferencesKey("notification_log_expiry_sent")
    private val captureActionsKey = booleanPreferencesKey("capture_actions")
    private val captureAlertsKey = booleanPreferencesKey("capture_alerts")
    private val budgetAlertsKey = booleanPreferencesKey("budget_alerts")
    private val weeklySummaryKey = booleanPreferencesKey("weekly_summary")
    private val notificationTimeKey = intPreferencesKey("notification_minute_of_day")
    private val budgetAlertPercentKey = intPreferencesKey("budget_alert_percent")
    private val summaryDayKey = intPreferencesKey("summary_day")
    private val routineSentKey = stringPreferencesKey("notification_routine_sent")
    private val summarySentKey = stringPreferencesKey("notification_summary_sent")
    private val budgetSentKey = stringPreferencesKey("notification_budgets_sent")
    private val cardRemindersKey = stringPreferencesKey("notification_cards_reminded")
    private val dueSnoozesKey = stringPreferencesKey("notification_due_snoozes")
    private val dueDaySentKey = stringPreferencesKey("notification_due_day_sent")
    private val captureAlertSentKey = booleanPreferencesKey("notification_capture_alert_sent")
    private val backupRemindersKey = booleanPreferencesKey("backup_reminders")
    private val backupReminderSentKey = booleanPreferencesKey("notification_backup_reminder_sent")
    private val lastBackupKey = longPreferencesKey("last_verified_backup_ms")
    private val scheduledFolderKey = stringPreferencesKey("scheduled_backup_folder")
    private val scheduledPasswordKey = stringPreferencesKey("scheduled_backup_password")
    private val scheduledSavedKey = longPreferencesKey("scheduled_backup_saved_ms")
    private val scheduledFilesKey = stringPreferencesKey("scheduled_backup_files")
    private val scheduledIssueKey = stringPreferencesKey("scheduled_backup_issue")
    private val scheduledPendingKey = stringPreferencesKey("scheduled_backup_pending")
    private val scheduledAlertSentKey = booleanPreferencesKey("notification_scheduled_backup_sent")
    private val payScheduleKey = stringPreferencesKey("pay_schedule")
    private val payScheduleExceptionsKey = stringPreferencesKey("pay_schedule_exceptions")
    private val setupGuideDismissedKey = booleanPreferencesKey("setup_guide_dismissed")
    private val setupGuideSkippedKey = stringPreferencesKey("setup_guide_skipped")
    private val setupGuideReadKey = stringPreferencesKey("setup_guide_read")
    private val setupGuideTourKey = booleanPreferencesKey("setup_guide_tour")
    private fun pinStateOf(prefs: Preferences): PinState {
        val hash = prefs[pinHashKey]
        val salt = prefs[pinSaltKey]
        return when {
            hash == null && salt == null -> PinState.None
            hash == null || salt == null -> PinState.Unreadable
            runCatching { Base64.decode(hash); Base64.decode(salt) }.isSuccess -> PinState.Set
            else -> PinState.Unreadable
        }
    }
    val recentSearches = data.map(::readSearches).distinctUntilChanged()
    val appearance = data.map { prefs -> Appearance(
        NotiflyPalette.entries.firstOrNull { it.name == prefs[paletteKey] } ?: NotiflyPalette.Ube,
        ThemeMode.entries.firstOrNull { it.name == prefs[themeModeKey] } ?: ThemeMode.SYSTEM,
    ) }.distinctUntilChanged()
    val palette = appearance.map { it.palette }.distinctUntilChanged()
    val themeMode = appearance.map { it.themeMode }.distinctUntilChanged()
    val onboardingComplete = data.map { it[onboardingKey] ?: false }
    val hideAmounts = data.map { it[hideAmountsKey] ?: false }
    /** The Transactions "Hide interest & cashback" filter. */
    val hideRewards = data.map { it[hideRewardsKey] ?: false }.distinctUntilChanged()
    /** Device-local Home order; an empty list preserves repository ordering. */
    val homeAccountOrder = data.map { prefs ->
        prefs[homeAccountOrderKey]?.split(',')?.mapNotNull(String::toLongOrNull)?.distinct().orEmpty()
    }
    val keepRawText = data.map { it[retentionKey] ?: false }
    val crashReporting = data.map { it[crashReportingKey] ?: false }
    /** The user chose the downloaded accurate text recognition model. Not backed up: the file stays on this device. */
    val accurateOcr = data.map { it[accurateOcrKey] ?: false }
    val usageStatistics = data.map { it[usageStatisticsKey] ?: false }
    /** Reads the lock settings without the cosmetic fallback: any failure is [PinState.Unreadable], never "no PIN". */
    val pinState: Flow<PinState> = store.data.map(::pinStateOf)
        .catch { if (it is CancellationException) throw it else emit(PinState.Unreadable) }
        .distinctUntilChanged()
    /** True for [PinState.Unreadable] too, so quiet-mode surfaces (widgets, reminders) hide amounts when the lock is unknown. */
    val pinSet = pinState.map { it != PinState.None }.distinctUntilChanged()
    val biometricUnlock = data.map { it[pinHashKey] != null && (it[biometricKey] ?: false) }
    val monthlyBudget = data.map { it[monthlyBudgetKey] }
    /** Days before a bill's due date to remind (0 = the day itself), or null when reminders are off. */
    val billReminderDays = data.map { it[billReminderDaysKey] }
    val billPromptDismissed = data.map { it[billPromptDismissedKey] ?: false }
    val notificationSettings = data.map { prefs -> NotificationSettings(
        reviewReminders = prefs[reviewRemindersKey] ?: false,
        goalReminders = prefs[goalRemindersKey] ?: false,
        captureActions = prefs[captureActionsKey] ?: false,
        captureAlerts = prefs[captureAlertsKey] ?: false,
        budgetAlerts = prefs[budgetAlertsKey] ?: false,
        weeklySummary = prefs[weeklySummaryKey] ?: false,
        minuteOfDay = prefs[notificationTimeKey]?.takeIf { it in 0..1439 } ?: 18 * 60,
        budgetPercent = prefs[budgetAlertPercentKey]?.takeIf { it in 1..100 } ?: 80,
        summaryDay = prefs[summaryDayKey]?.takeIf { it in 1..7 } ?: 1,
        backupReminders = prefs[backupRemindersKey] ?: false,
        logExpiryReminders = prefs[logExpiryRemindersKey] ?: false,
    ) }.distinctUntilChanged()
    val goalReminders: Flow<Boolean> = data.map { it[goalRemindersKey] ?: false }
    // Delivery history stays on this device and is deliberately excluded from backups.
    val routineNotificationSent = data.map { it[routineSentKey] }
    /** Days a notification log entry is kept. A value from elsewhere that is not offered falls back to the default. */
    val logRetentionDays = data.map(::logRetentionDaysOf).distinctUntilChanged()
    private fun logRetentionDaysOf(prefs: Preferences) =
        prefs[logRetentionDaysKey]?.takeIf { it in RawCapture.RETENTION_CHOICES } ?: RawCapture.DEFAULT_RETENTION_DAYS
    /** Like [logRetentionDays], but null when storage can't be read, so a longer choice never loses entries to the default. */
    suspend fun logRetentionDaysOrNull(): Int? = try { logRetentionDaysOf(store.data.first()) } catch (_: IOException) { null }
    /** Local date the log expiry reminder last posted. */
    val logExpirySent = data.map { it[logExpirySentKey] }
    val weeklySummarySent = data.map { it[summarySentKey] }
    val budgetAlertsSent = data.map { it[budgetSentKey]?.split('|')?.filter(String::isNotEmpty)?.toSet().orEmpty() }
    /** Card account id to the due date already reminded, one entry per card. */
    val cardRemindersSent: Flow<Map<Long, LocalDate>> = data.map { it[cardRemindersKey].decodeCardReminders() }
    /** Due reminder key to the epoch millisecond its snooze ends. */
    val dueReminderSnoozes: Flow<Map<String, Long>> = data.map { it[dueSnoozesKey].decodeDueSnoozes() }
    /** Due reminder keys already reminded on their due date. */
    val dueDayRemindersSent: Flow<Set<String>> = data.map { it[dueDaySentKey].decodeDueKeys() }
    val captureAlertSent = data.map { it[captureAlertSentKey] ?: false }
    val backupReminderSent = data.map { it[backupReminderSentKey] ?: false }
    /** When this installation last saved a backup file it then read back. Not backed up, so a restore never changes it. */
    val lastBackup = data.map { prefs -> prefs[lastBackupKey]?.let(Instant::fromEpochMilliseconds) }.distinctUntilChanged()
    /** Null while scheduled backups are off. Not backed up: the password opens only with this device's key. */
    val scheduledBackup: Flow<ScheduledBackup?> = data.map { prefs ->
        ScheduledBackup(
            folder = prefs[scheduledFolderKey] ?: return@map null,
            sealedPassword = prefs[scheduledPasswordKey].orEmpty(),
            lastSavedAt = Instant.fromEpochMilliseconds(prefs[scheduledSavedKey] ?: 0),
            files = prefs[scheduledFilesKey]?.lines()?.filter(String::isNotEmpty).orEmpty(),
            issue = prefs[scheduledIssueKey]?.let { name -> ScheduledBackupIssue.entries.firstOrNull { it.name == name } },
        )
    }.distinctUntilChanged()
    /** The file being written now, or the one a killed process left unfinished. */
    val scheduledBackupPending = data.map { it[scheduledPendingKey] }
    val scheduledBackupAlertSent = data.map { it[scheduledAlertSentKey] ?: false }
    /** Null until the user sets a pay schedule, or when the stored value cannot be read. */
    val paySchedule = data.map { prefs -> prefs[payScheduleKey]?.let { decodePaySchedule(it, prefs[payScheduleExceptionsKey]) } }
    // Setup guide progress is per device and deliberately left out of backups: a restored phone re-derives it from real state.
    val setupGuideDismissed = data.map { it[setupGuideDismissedKey] ?: false }.distinctUntilChanged()
    val setupGuideSkipped = data.map { it[setupGuideSkippedKey].idSet() }.distinctUntilChanged()
    val setupGuideRead = data.map { it[setupGuideReadKey].idSet() }.distinctUntilChanged()
    /** True while a demo the setup guide started is running, so any way out of it returns to the guide. */
    val setupGuideTour = data.map { it[setupGuideTourKey] ?: false }.distinctUntilChanged()
    /** Monthly limit per spending category, keyed by category name. */
    val categoryBudgets = data.map { prefs ->
        prefs.asMap().entries.filter { it.key.name.startsWith(CATEGORY_BUDGET_PREFIX) }
            .associate { it.key.name.removePrefix(CATEGORY_BUDGET_PREFIX) to it.value as Long }
    }
    /** Keyed by package name; each value is stored as `minor@epochMillis`. */
    val accountBalances = data.map { prefs ->
        prefs.asMap().entries.filter { it.key.name.startsWith(ACCOUNT_BALANCE_PREFIX) }.mapNotNull { (key, value) ->
            val (minor, at) = (value as String).split('@').takeIf { it.size == 2 } ?: return@mapNotNull null
            key.name.removePrefix(ACCOUNT_BALANCE_PREFIX) to
                ManualBalance(minor.toLongOrNull() ?: return@mapNotNull null, Instant.fromEpochMilliseconds(at.toLongOrNull() ?: return@mapNotNull null))
        }.toMap()
    }
    /** Called only after the idempotent Room import has committed. */
    suspend fun clearLegacyLedgerPreferences() {
        store.edit { prefs ->
            prefs.asMap().keys.filter { it.name.startsWith(ACCOUNT_BALANCE_PREFIX) || it.name.startsWith(CATEGORY_BUDGET_PREFIX) }
                .forEach { prefs.remove(it) }
        }
    }

    suspend fun setPalette(value: NotiflyPalette) { store.edit { it[paletteKey] = value.name } }

    // App lock state stays on this device: a backup must never set or clear the PIN.
    private val backupStrings = listOf(recentSearchesKey, savedViewsKey, paletteKey, themeModeKey, homeAccountOrderKey, payScheduleKey,
        payScheduleExceptionsKey)
    private val backupBooleans = listOf(onboardingKey, hideAmountsKey, hideRewardsKey, retentionKey, crashReportingKey, billPromptDismissedKey,
        reviewRemindersKey, captureAlertsKey, budgetAlertsKey, weeklySummaryKey, goalRemindersKey, backupRemindersKey, logExpiryRemindersKey)
    private val backupLongs = listOf(monthlyBudgetKey)
    private val backupInts = listOf(billReminderDaysKey, notificationTimeKey, budgetAlertPercentKey, summaryDayKey, logRetentionDaysKey)

    /** One `name=base64(value)` line per set backup key. */
    suspend fun backup(): String {
        val prefs = data.first()
        return (backupStrings + backupBooleans + backupLongs + backupInts).mapNotNull { key ->
            prefs[key]?.let { "${key.name}=${Base64.encode(it.toString().encodeToByteArray())}" }
        }.joinToString("\n")
    }

    /** Replaces every backup key; unknown and app-lock keys in [backup] are ignored. Throws before writing if malformed. */
    suspend fun restore(backup: String) {
        val values = backup.lines().filter(String::isNotBlank).associate { line ->
            val parts = line.split('=', limit = 2)
            require(parts.size == 2) { "Malformed preference line" }
            parts[0] to Base64.decode(parts[1]).decodeToString()
        }
        val booleans = backupBooleans.associateWith { values[it.name]?.toBooleanStrict() }
        val longs = backupLongs.associateWith { values[it.name]?.toLong() }
        val ints = backupInts.associateWith { values[it.name]?.toInt() }
        store.edit { prefs ->
            backupStrings.forEach { key -> values[key.name]?.let { prefs[key] = it } ?: prefs.remove(key) }
            booleans.forEach { (key, value) -> if (value != null) prefs[key] = value else prefs.remove(key) }
            longs.forEach { (key, value) -> if (value != null) prefs[key] = value else prefs.remove(key) }
            ints.forEach { (key, value) -> if (value != null) prefs[key] = value else prefs.remove(key) }
        }
    }
    suspend fun setThemeMode(value: ThemeMode) { store.edit { it[themeModeKey] = value.name } }
    suspend fun completeOnboarding() { store.edit { it[onboardingKey] = true } }
    suspend fun resetOnboarding() { store.edit { it[onboardingKey] = false } }
    suspend fun setHideAmounts(value: Boolean) { store.edit { it[hideAmountsKey] = value } }
    suspend fun setHideRewards(value: Boolean) { store.edit { it[hideRewardsKey] = value } }
    suspend fun setHomeAccountOrder(ids: List<Long>) { store.edit { it[homeAccountOrderKey] = ids.distinct().joinToString(",") } }
    suspend fun setKeepRawText(value: Boolean) { store.edit { it[retentionKey] = value } }
    suspend fun setCrashReporting(value: Boolean) { store.edit { it[crashReportingKey] = value } }
    suspend fun setAccurateOcr(value: Boolean) { store.edit { it[accurateOcrKey] = value } }
    suspend fun setUsageStatistics(value: Boolean) { store.edit { it[usageStatisticsKey] = value } }
    /**
     * Stores the reminder lead time in days (zero means due day); null disables reminders.
     * Values are stored without range validation. Preference-write failures propagate.
     */
    suspend fun setBillReminderDays(days: Int?) { store.edit { if (days == null) it.remove(billReminderDaysKey) else it[billReminderDaysKey] = days } }
    /** Persists whether the Bills reminder prompt is dismissed; preference-write failures propagate. */
    suspend fun setBillPromptDismissed(value: Boolean) { store.edit { it[billPromptDismissedKey] = value } }
    suspend fun setReviewReminders(value: Boolean) { store.edit { it[reviewRemindersKey] = value } }
    suspend fun setLogRetentionDays(days: Int) {
        require(days in RawCapture.RETENTION_CHOICES) { "Choose one of the listed times." }
        store.edit { it[logRetentionDaysKey] = days }
    }
    suspend fun setLogExpiryReminders(value: Boolean) { store.edit { it[logExpiryRemindersKey] = value } }
    suspend fun setGoalReminders(value: Boolean) { store.edit { it[goalRemindersKey] = value } }
    suspend fun setCaptureActions(value: Boolean) { store.edit { it[captureActionsKey] = value } }
    suspend fun setCaptureAlerts(value: Boolean) { store.edit { it[captureAlertsKey] = value } }
    suspend fun setBudgetAlerts(value: Boolean) { store.edit { it[budgetAlertsKey] = value } }
    suspend fun setWeeklySummary(value: Boolean) { store.edit { it[weeklySummaryKey] = value } }
    suspend fun setNotificationTime(minuteOfDay: Int) {
        require(minuteOfDay in 0..1439)
        store.edit { it[notificationTimeKey] = minuteOfDay }
    }
    suspend fun setBudgetAlertPercent(percent: Int) {
        require(percent in 1..100)
        store.edit { it[budgetAlertPercentKey] = percent }
    }
    suspend fun setSummaryDay(day: Int) {
        require(day in 1..7)
        store.edit { it[summaryDayKey] = day }
    }
    suspend fun markRoutineNotificationSent(today: String, summaryWeek: String? = null, budgetKeys: Set<String>? = null, logExpiry: Boolean = false) {
        store.edit {
            it[routineSentKey] = today
            if (logExpiry) it[logExpirySentKey] = today
            if (summaryWeek != null) it[summarySentKey] = summaryWeek
            if (budgetKeys != null) it[budgetSentKey] = budgetKeys.joinToString("|")
        }
    }
    /** Replaces [accountId]'s entry, so storage stays at one entry per card. */
    suspend fun markCardReminded(accountId: Long, dueOn: LocalDate) {
        store.edit {
            val kept = it[cardRemindersKey].decodeCardReminders() - accountId
            it[cardRemindersKey] = (kept + (accountId to dueOn)).entries.joinToString("|") { (id, on) -> "$id:${on.toEpochDays()}" }
        }
    }
    /** Snoozes [key] until [untilMillis]; null clears it. */
    suspend fun setDueReminderSnooze(key: String, untilMillis: Long?) {
        store.edit {
            val kept = it[dueSnoozesKey].decodeDueSnoozes() - key
            it[dueSnoozesKey] = (if (untilMillis == null) kept else kept + (key to untilMillis)).encodeDueSnoozes()
        }
    }
    suspend fun markDueDayReminded(key: String) {
        store.edit { it[dueDaySentKey] = (it[dueDaySentKey].decodeDueKeys() + key).joinToString("|") }
    }
    /** Drops snoozes and due-day marks whose keys are not in [current], so paid, edited and deleted payments lapse. */
    suspend fun retainDueReminderState(current: Set<String>) {
        store.edit {
            it[dueSnoozesKey] = it[dueSnoozesKey].decodeDueSnoozes().filterKeys(current::contains).encodeDueSnoozes()
            it[dueDaySentKey] = it[dueDaySentKey].decodeDueKeys().filter(current::contains).joinToString("|")
        }
    }
    suspend fun setCaptureAlertSent(value: Boolean) { store.edit { it[captureAlertSentKey] = value } }
    suspend fun setBackupReminders(value: Boolean) { store.edit { it[backupRemindersKey] = value } }
    /** Marks the reminder sent only if [checked] is still the last backup, so a backup saved meanwhile stays re-armed. */
    suspend fun markBackupReminderSent(checked: Instant?) {
        store.edit { if (it[lastBackupKey] == checked?.toEpochMilliseconds()) it[backupReminderSentKey] = true }
    }
    /** Call only after the saved file was read back; a new backup also re-arms the reminder. */
    suspend fun setLastBackup(at: Instant) { store.edit { it[lastBackupKey] = at.toEpochMilliseconds(); it[backupReminderSentKey] = false } }
    suspend fun setScheduledBackupPending(file: String?) {
        store.edit { if (file == null) it.remove(scheduledPendingKey) else it[scheduledPendingKey] = file }
    }
    /** Call only after [file] was read back. It also turns scheduled backups on, or moves them to a new [folder]. */
    suspend fun saveScheduledBackup(folder: String, sealedPassword: String, file: String, at: Instant) {
        store.edit {
            val earlier = it[scheduledFilesKey]?.takeIf { _ -> it[scheduledFolderKey] == folder }
            it[scheduledFolderKey] = folder
            it[scheduledPasswordKey] = sealedPassword
            it[scheduledSavedKey] = at.toEpochMilliseconds()
            it[scheduledFilesKey] = listOfNotNull(file, earlier).joinToString("\n")
            it.remove(scheduledIssueKey)
            it.remove(scheduledPendingKey)
            it.remove(scheduledAlertSentKey)
            it[lastBackupKey] = at.toEpochMilliseconds()
            it[backupReminderSentKey] = false
        }
    }
    suspend fun retainScheduledBackupFiles(files: List<String>) { store.edit { it[scheduledFilesKey] = files.joinToString("\n") } }
    suspend fun failScheduledBackup(issue: ScheduledBackupIssue) {
        store.edit {
            it.remove(scheduledPendingKey)
            if (it[scheduledFolderKey] != null) it[scheduledIssueKey] = issue.name
        }
    }
    suspend fun setScheduledBackupAlertSent(value: Boolean) { store.edit { it[scheduledAlertSentKey] = value } }
    /** Turns scheduled backups off and erases the stored password with them. */
    suspend fun clearScheduledBackup() {
        store.edit { prefs ->
            listOf(scheduledFolderKey, scheduledPasswordKey, scheduledSavedKey, scheduledFilesKey, scheduledIssueKey,
                scheduledPendingKey, scheduledAlertSentKey).forEach { prefs.remove(it) }
        }
    }
    suspend fun setSetupGuideDismissed(value: Boolean) { store.edit { it[setupGuideDismissedKey] = value } }
    suspend fun setSetupStepSkipped(id: String, skipped: Boolean) { store.edit { it[setupGuideSkippedKey] = it[setupGuideSkippedKey].idSet().let { s -> if (skipped) s + id else s - id }.joinToString("|") } }
    suspend fun markSetupStepRead(id: String) { store.edit { it[setupGuideReadKey] = (it[setupGuideReadKey].idSet() + id).joinToString("|") } }
    suspend fun setSetupGuideTour(value: Boolean) { store.edit { it[setupGuideTourKey] = value } }
    private fun String?.idSet() = this?.split('|')?.filter(String::isNotEmpty)?.toSet().orEmpty()
    suspend fun setPaySchedule(value: PaySchedule?) {
        store.edit {
            if (value == null) it.remove(payScheduleKey) else it[payScheduleKey] = value.encode()
            value?.encodeExceptions()?.let { exceptions -> it[payScheduleExceptionsKey] = exceptions } ?: it.remove(payScheduleExceptionsKey)
        }
    }
    /** Stores the monthly limit in minor units, or removes it when [minor] is null. */
    suspend fun setMonthlyBudget(minor: Long?) { store.edit { if (minor == null) it.remove(monthlyBudgetKey) else it[monthlyBudgetKey] = minor } }
    /** Stores a balance in minor units and its cutoff time for [packageName], or removes it when null. */
    suspend fun setAccountBalance(packageName: String, balance: ManualBalance?) {
        val key = stringPreferencesKey(ACCOUNT_BALANCE_PREFIX + packageName)
        store.edit { if (balance == null) it.remove(key) else it[key] = "${balance.minor}@${balance.setAt.toEpochMilliseconds()}" }
    }
    /** Stores a monthly limit in minor units for the exact category name, or removes it when null. */
    suspend fun setCategoryBudget(category: String, minor: Long?) {
        val key = longPreferencesKey(CATEGORY_BUDGET_PREFIX + category)
        store.edit { if (minor == null) it.remove(key) else it[key] = minor }
    }

    /**
     * Stores only a salted PBKDF2 hash of [pin]; the PIN itself is never persisted.
     * Resets failed attempts and lockout. Hashing and preference-write failures propagate.
     *
     * @throws IllegalArgumentException if [pin] is not exactly [PIN_LENGTH] digits.
     */
    suspend fun setPin(pin: String) {
        require(pin.length == PIN_LENGTH && pin.all(Char::isDigit)) { "PIN must be $PIN_LENGTH digits" }
        val salt = pinSalt()
        val hash = withContext(Dispatchers.Default) { pbkdf2(pin, salt) }
        store.edit {
            it[pinSaltKey] = Base64.encode(salt)
            it[pinHashKey] = Base64.encode(hash)
            it.remove(pinFailuresKey)
            it.remove(pinLockedUntilKey)
            it.remove(pinLockoutsKey)
        }
    }
    /** Removes the PIN, biometric opt-in, failed attempts, and lockout; storage failures propagate. */
    suspend fun clearPin() {
        store.edit {
            it.remove(pinHashKey)
            it.remove(pinSaltKey)
            it.remove(biometricKey)
            it.remove(pinFailuresKey)
            it.remove(pinLockedUntilKey)
            it.remove(pinLockoutsKey)
        }
    }
    /** Stores the biometric opt-in; [biometricUnlock] remains false until a PIN hash is present. */
    suspend fun setBiometricUnlock(value: Boolean) { store.edit { it[biometricKey] = value } }
    /** After a biometric unlock, restarts lockout doubling like a correct PIN does. An active lockout is left as is. */
    suspend fun resetPinFailures() { store.edit { it.remove(pinFailuresKey); it.remove(pinLockoutsKey) } }
    /** Seconds left on a PIN lockout, rounded up, or 0. Biometric unlock must honor it too. Read failures propagate: an unreadable lockout is not "no lockout". */
    suspend fun lockoutSeconds(now: Instant = Clock.System.now()): Long {
        val left = (store.data.first()[pinLockedUntilKey] ?: 0L) - now.toEpochMilliseconds()
        return if (left > 0) (left + 999) / 1000 else 0L
    }
    /**
     * Checks [pin]; every [MAX_PIN_FAILURES] consecutive misses locks entry for [PIN_LOCKOUT], doubling with each
     * lockout since the last match up to [MAX_LOCKOUT_DOUBLINGS].
     * [now] determines lockout expiry; remaining seconds are rounded up. A match clears failures.
     * Without an active lockout, returns [PinResult.Ok] only when neither hash nor salt is stored.
     * A read [IOException], or a hash and salt that are half-present or undecodable, returns [PinResult.Unavailable].
     * Hashing failures and preference-write failures propagate.
     */
    suspend fun verifyPin(pin: String, now: Instant = Clock.System.now()): PinResult {
        val prefs = try { store.data.first() } catch (_: IOException) { return PinResult.Unavailable }
        val lockLeft = ((prefs[pinLockedUntilKey] ?: 0L) - now.toEpochMilliseconds()).let { if (it > 0) (it + 999) / 1000 else 0L }
        if (lockLeft > 0) return PinResult.LockedFor(lockLeft)
        val nowMillis = now.toEpochMilliseconds()
        when (pinStateOf(prefs)) {
            PinState.None -> return PinResult.Ok
            PinState.Unreadable -> return PinResult.Unavailable
            PinState.Set -> Unit
        }
        val hash = Base64.decode(prefs[pinHashKey]!!)
        val salt = Base64.decode(prefs[pinSaltKey]!!)
        val matches = withContext(Dispatchers.Default) { constantTimeEquals(pbkdf2(pin, salt), hash) }
        var lockout: Duration? = null
        store.edit {
            if (matches) { it.remove(pinFailuresKey); it.remove(pinLockedUntilKey); it.remove(pinLockoutsKey); return@edit }
            val failures = (it[pinFailuresKey] ?: 0) + 1
            if (failures < MAX_PIN_FAILURES) { it[pinFailuresKey] = failures; return@edit }
            val lockouts = (it[pinLockoutsKey] ?: 0) + 1
            val duration = PIN_LOCKOUT * (1 shl (lockouts - 1).coerceAtMost(MAX_LOCKOUT_DOUBLINGS))
            it.remove(pinFailuresKey)
            it[pinLockoutsKey] = lockouts
            it[pinLockedUntilKey] = nowMillis + duration.inWholeMilliseconds
            lockout = duration
        }
        return when {
            matches -> PinResult.Ok
            else -> lockout?.let { PinResult.LockedFor(it.inWholeSeconds) } ?: PinResult.Wrong
        }
    }
}

private fun String?.decodeDueKeys(): Set<String> = this?.split('|')?.filter(String::isNotEmpty)?.toSet().orEmpty()
private fun String?.decodeDueSnoozes(): Map<String, Long> = this?.split('|').orEmpty().mapNotNull { entry ->
    val (key, until) = entry.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
    until.toLongOrNull()?.let { key to it }
}.toMap()
private fun Map<String, Long>.encodeDueSnoozes() = entries.joinToString("|") { (key, until) -> "$key=$until" }

private fun String?.decodeCardReminders(): Map<Long, LocalDate> = this?.split('|').orEmpty().mapNotNull { entry ->
    val (id, day) = entry.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
    val on = day.toIntOrNull()?.let { runCatching { LocalDate.fromEpochDays(it) }.getOrNull() }
    id.toLongOrNull()?.let { key -> on?.let { key to it } }
}.toMap()
