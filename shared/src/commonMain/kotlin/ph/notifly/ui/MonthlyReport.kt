package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

/** The transaction table stops here so a huge month can't exhaust memory while drawing; totals always count every row. */
internal const val MAX_REPORT_ROWS = 5_000

/** The summary is always printed; the person can leave the other sections out. */
data class ReportSections(val categories: Boolean = true, val accounts: Boolean = true, val transactions: Boolean = true)

enum class ReportRowKind { INCOME, EXPENSE, TRANSFER }

/** One printed transaction. [account] is "From → To" for a transfer. Notes, tags, source apps and capture text are never copied here. */
data class ReportRow(val date: LocalDate, val title: String, val category: String, val account: String, val amountMinor: Long, val kind: ReportRowKind)

/** Per-account movement. Transfers count at their principal on both ends, so lines can sum to more than the overall transfer figures. */
data class ReportAccountLine(val name: String, val type: AccountType, val income: Long, val spent: Long, val transfersIn: Long, val transfersOut: Long)

/**
 * Everything a monthly report prints, in exact minor units. Income, spending and categories follow the Stats screen
 * ([rangeInsights] over [ph.notifly.domain.model.personalSpendingRows]); transfers are never income or spending, but their fees are spending.
 */
data class MonthlyReport(
    val start: LocalDate,
    val end: LocalDate,
    /** True when [end] is today rather than the month's last day. */
    val inProgress: Boolean,
    val allAccounts: Boolean,
    val accountNames: List<String>,
    val income: Long,
    /** Includes [transferFees]. */
    val spent: Long,
    /** Spending taken out for refunds, shared costs and debt repayments, so [spent] is the person's own share. */
    val adjustments: Long,
    val transfersWithin: Long,
    val transfersOut: Long,
    val transfersIn: Long,
    val transferFees: Long,
    val incomeCategories: List<CategorySpend>,
    val expenseCategories: List<CategorySpend>,
    val accountLines: List<ReportAccountLine>,
    /** At most [MAX_REPORT_ROWS], oldest first. */
    val rows: List<ReportRow>,
    val rowCount: Int,
    /** Rows in the period that wait for review or duplicate resolution and are left out of every figure. */
    val unconfirmed: Int,
) {
    val net get() = income - spent
    val rowsTruncated get() = rowCount > rows.size
}

/** The first day of the month before [today]'s: the default for a new report. */
internal fun lastCompletedMonth(today: LocalDate): LocalDate = LocalDate(today.year, today.month, 1).minus(1, DateTimeUnit.MONTH)

internal fun reportMonthLabel(month: LocalDate) = "${month.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${month.year}"

/**
 * Builds the report for the calendar month starting [month], through [today] when that month is not over.
 * [rows] are personal-spending rows and [grossRows] the stored ones, both including rows of every status; [excluded] holds
 * debt disbursements, which Stats also leaves out. An empty [selected] means every account; otherwise income and expenses
 * need their account selected, and a transfer is within the selection, out of it or into it by where its two ends sit.
 */
internal fun monthlyReport(
    rows: List<Transaction>, grossRows: List<Transaction>, accounts: List<Account>, excluded: Set<Long>,
    month: LocalDate, today: LocalDate, zone: TimeZone, selected: Set<Long> = emptySet(),
    parentOf: Map<String, String> = emptyMap(), incomeParentOf: Map<String, String> = emptyMap(),
): MonthlyReport {
    val start = LocalDate(month.year, month.month, 1)
    val monthEnd = start.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
    require(start <= today) { "A report can't start after today." }
    val end = minOf(monthEnd, today)
    val all = selected.isEmpty()
    fun chosen(id: Long?) = id != null && (all || id in selected)
    fun scoped(list: List<Transaction>) = list.filter { it.id !in excluded && chosen(it.accountId) }

    val flow = rangeInsights(scoped(rows), start, end, zone, parentOf = parentOf, incomeParentOf = incomeParentOf)
    val gross = rangeInsights(scoped(grossRows), start, end, zone)

    val period = rows.filter { it.id !in excluded && it.occurredAt.toLocalDateTime(zone).date in start..end }
    val touching = period.filter { chosen(it.accountId) || (it.type == TransactionType.TRANSFER && chosen(it.toAccountId)) }
    val confirmed = touching.filter { it.status == TransactionStatus.CONFIRMED }
    val transfers = confirmed.filter { it.type == TransactionType.TRANSFER }
    fun sumOf(predicate: (Transaction) -> Boolean) = transfers.filter(predicate).sumOf { it.amountMinor }
    val within = sumOf { chosen(it.accountId) && chosen(it.toAccountId) }
    val out = sumOf { chosen(it.accountId) && !chosen(it.toAccountId) }
    val into = sumOf { !chosen(it.accountId) && chosen(it.toAccountId) }

    val names = accounts.associate { it.id to it.name }
    val tableRows = confirmed.sortedWith(compareBy({ it.occurredAt }, { it.id })).flatMap { t ->
        val date = t.occurredAt.toLocalDateTime(zone).date
        when (t.type) {
            TransactionType.INCOME, TransactionType.EXPENSE ->
                if (t.amountMinor <= 0) emptyList() else listOf(ReportRow(date, t.title, t.category, names[t.accountId].orEmpty(), t.amountMinor,
                    if (t.type == TransactionType.INCOME) ReportRowKind.INCOME else ReportRowKind.EXPENSE))
            TransactionType.TRANSFER -> listOfNotNull(
                ReportRow(date, t.title, "Transfer", "${names[t.accountId].orEmpty()} → ${t.toAccountId?.let(names::get) ?: "Unassigned"}", t.amountMinor, ReportRowKind.TRANSFER),
                if (chosen(t.accountId) && t.feeMinor > 0) ReportRow(date, "Transfer fee · ${t.title}", TRANSFER_FEES, names[t.accountId].orEmpty(), t.feeMinor, ReportRowKind.EXPENSE) else null,
            )
        }
    }

    val lines = accounts.filter { chosen(it.id) }.mapNotNull { account ->
        val own = confirmed.filter { it.accountId == account.id }
        val line = ReportAccountLine(
            account.name, account.type,
            income = own.filter { it.type == TransactionType.INCOME }.sumOf { it.amountMinor },
            spent = own.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountMinor } + own.filter { it.type == TransactionType.TRANSFER }.sumOf { it.feeMinor },
            transfersIn = transfers.filter { it.toAccountId == account.id }.sumOf { it.amountMinor },
            transfersOut = own.filter { it.type == TransactionType.TRANSFER }.sumOf { it.amountMinor },
        )
        line.takeIf { it.income != 0L || it.spent != 0L || it.transfersIn != 0L || it.transfersOut != 0L }
    }

    return MonthlyReport(
        start = start, end = end, inProgress = end < monthEnd, allAccounts = all,
        accountNames = if (all) emptyList() else accounts.filter { it.id in selected }.map { it.name },
        income = flow.current.income, spent = flow.current.spent, adjustments = gross.current.spent - flow.current.spent,
        transfersWithin = within, transfersOut = out, transfersIn = into,
        transferFees = transfers.filter { chosen(it.accountId) }.sumOf { it.feeMinor },
        incomeCategories = flow.incomeCategories, expenseCategories = flow.categories,
        accountLines = lines, rows = tableRows.take(MAX_REPORT_ROWS), rowCount = tableRows.size,
        unconfirmed = touching.count { it.status != TransactionStatus.CONFIRMED },
    )
}
