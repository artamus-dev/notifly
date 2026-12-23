package ph.notifly.domain.model

/** Local notification choices. Posting still requires the platform's permission and channel settings. */
data class NotificationSettings(
    val reviewReminders: Boolean = false,
    val captureAlerts: Boolean = false,
    val budgetAlerts: Boolean = false,
    val weeklySummary: Boolean = false,
    val minuteOfDay: Int = 18 * 60,
    val budgetPercent: Int = 80,
    /** ISO weekday: Monday = 1, Sunday = 7. */
    val summaryDay: Int = 1,
    val goalReminders: Boolean = false,
    val backupReminders: Boolean = false,
    val captureActions: Boolean = false,
    /** Warns when many unreviewed items are about to lose their notification log entries. */
    val logExpiryReminders: Boolean = false,
) {
    init {
        require(minuteOfDay in 0..1439)
        require(budgetPercent in 1..100)
        require(summaryDay in 1..7)
    }
}
