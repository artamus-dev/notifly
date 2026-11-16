package ph.notifly.domain.model

import kotlin.time.Instant

/** What a ledger holds, for comparing a backup file with this device before a restore. Counts only, no amounts. */
data class LedgerSummary(val transactions: Long, val accounts: Long, val firstAdded: Instant?, val lastAdded: Instant?)
