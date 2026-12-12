package ph.notifly.domain.model

enum class MappedDateFormat(val label: String) { ISO("2026-03-31"), DAY_FIRST("31/03/2026"), MONTH_FIRST("03/31/2026") }

/** Which CSV columns hold what. Column names only; amounts are never stored here. [amount] is signed (negative = expense); otherwise [debit] and [credit] are separate columns. */
data class ColumnMapping(val name: String, val date: String, val description: String, val amount: String? = null,
    val debit: String? = null, val credit: String? = null, val reference: String? = null, val dateFormat: MappedDateFormat = MappedDateFormat.ISO) {
    fun isComplete() = date.isNotBlank() && description.isNotBlank() && (!amount.isNullOrBlank() || (!debit.isNullOrBlank() && !credit.isNullOrBlank()))
}
