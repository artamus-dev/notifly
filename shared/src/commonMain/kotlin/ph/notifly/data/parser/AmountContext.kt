package ph.notifly.data.parser

/** English evidence must be whole words, <10 words and <=2 physical lines from money. */
internal object AmountContexts {
    private const val number = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?"
    // Explicit Unicode whitespace: Android (ICU) and Kotlin/Native reject the JVM-only (?U) flag.
    private const val space = "\\t-\\r \\u001c-\\u001f\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000"
    private const val ws = "[$space]"
    private val money = Regex("(?i)(?<![a-z0-9_])(?:PHP|USD|EUR|GBP|₱|\\$|€|£|P(?=\\s*[0-9]))\\s*($number)(\\s*k)?(?![a-z0-9_]|[.,][0-9])")
    private val bare = Regex("(?i)\\byou (?:have )?(?:paid|received|sent)\\s+($number)(\\s*k)?\\s+(?:of\\s+)?GCash\\b")
    // These Philippine loan templates establish PHP; arbitrary bare numbers do not.
    private val loanPaid = Regex("(?i)\\bsuccessfully$ws+paid$ws+($number)($ws*k)?(?![a-z0-9_]|[.,][0-9])(?=$ws+for$ws+Mari$ws+Loan\\b)")
    private val loanDue = Regex("(?i)\\b(?:Mari$ws+Loan$ws+(?:cash$ws+loan$ws+)?repayment$ws+of$ws+|your$ws+SLoan$ws+has$ws+an$ws+amount$ws+of$ws+)($number)($ws*k)?(?![a-z0-9_]|[.,][0-9])(?=$ws+(?:is$ws+)?due$ws+on\\b)")
    private val compact = Regex("(?i)(?<![a-z0-9_.,])($number)(k)(?![a-z0-9_]|[.,][0-9])")
    private val tokens = Regex("[^$space]+")
    val inbound = listOf("received", "credited", "refund", "refunded", "deposited", "cash in", "cashback", "salary", "payroll", "added", "payout", "reimbursement", "incoming", "client paid")
    val outbound = listOf("paid", "payment", "debited", "sent", "purchase", "purchased", "withdrawn", "withdrawal", "cash out", "charged", "transferred", "spent", "repayment", "approved transaction", "credit transaction", "card transaction", "deducted", "transaction of", "for the amount of")
    val documents = listOf("receipt", "invoice")
    val bills = listOf("bill amount", "amount due", "bill of", "statement balance", "bill is", "loan repayment of", "SLoan has an amount of")
    val holds = listOf("hold", "pre-auth", "preauth", "authorization hold", "may differ")
    private val balances = listOf("balance is", "available balance", "current balance", "new balance", "balance:", "as of")
    private val noise = listOf("price change", "price alert", "price drop", "tracked flight", "tracked price", "prices updated", "offer", "save", "discount", "estimate", "budget", "otp", "verification code", "received this email", "mailing list", "newsletter")
    val incomplete = listOf("failed", "declined", "decline", "rejected", "reject", "denied", "not approved", "not authorized", "not authorised", "unsuccessful", "pending", "cancelled", "canceled")
    private val futureCharge = Regex("(?i)\\bwill$ws+be$ws+(?:debited|deducted|charged)\\b")
    private val failure = Regex("(?i)\\b(?:declin(?:e|ed)|reject(?:ed)?|denied|not$ws+approved|not$ws+authori[sz]ed|failed|unsuccessful)\\b")
    private val completedRefund = Regex("(?is)(?:\\b(?:received$ws+)?refund$ws+of$ws+.{0,40}\\bfor$ws+the$ws+rejected$ws+payment\\b|\\brefund$ws+of$ws+.{0,30}\\bcredited$ws+after$ws+the$ws+payment$ws+was$ws+denied\\b|\\bpayment$ws+rejected\\b.{0,30}\\byou$ws+were$ws+refunded\\b)")
    private val pendingRefund = Regex("(?i)\\brefund\\b.{0,30}\\b(?:pending|processing|not$ws+completed)\\b")
    private val sentenceBreak = Regex("\\.(?![0-9])|[!?;]")
    private val clauseBreak = Regex("(?i),(?=\\s)|\\band\\b")

    fun transactionStatus(text: String): String? {
        // Bare/loan/compact matches span their template wording; measure from the number itself.
        val amounts = money.findAll(text).map { it.range }.toList() +
            listOf(bare, loanPaid, loanDue, compact).flatMap { p -> p.findAll(text).map { it.groups[1]?.range ?: it.range } }
        fun close(start: Int, end: Int): Boolean {
            if (amounts.isEmpty()) return true
            for (amount in amounts) {
                if (start < amount.last + 1 && end > amount.first)
                    return tokens.findAll(text.substring(start, end)).count() < 20 && text.substring(start, end).count { it == '\n' } <= 2
                val gap = if (end <= amount.first) text.substring(end, amount.first) else text.substring(amount.last + 1, start)
                if (tokens.findAll(gap).count() < 10 && gap.count { it == '\n' } <= 2) return true
            }
            return false
        }
        val refund = completedRefund.find(text)
        if (refund != null && close(refund.range.first, refund.range.last + 1) && !pendingRefund.containsMatchIn(text)) return "refund"
        val failures = failure.findAll(text).filter { close(it.range.first, it.range.last + 1) }.toList()
        if (failures.isEmpty()) return null
        val positives = Regex("(?i)\\b(?:approved|successful|completed|refunded|credited)\\b").findAll(text)
            .filterNot { Regex("(?i)\\bnot$ws+$").containsMatchIn(text.substring(0, it.range.first)) }
        if (positives.any { positive -> failures.any { close(minOf(positive.range.first, it.range.first), maxOf(positive.range.last, it.range.last) + 1) } }) return "ambiguous"
        return "failed"
    }

    data class Evidence(val word: String, val distance: Int, val lines: Int)
    data class Context(val match: MatchResult, val text: String, val start: Int, val cue: Evidence?, val blocked: Boolean) {
        fun nearest(words: Collection<String>) = nearest(text, words, match.range.first - start, match.range.last + 1 - start)
        val factor: Double get() = when {
            blocked -> 0.0
            // Uncued money caps direction at 0.5 so it reaches review instead of a silent `other`.
            cue == null -> 0.5
            else -> (1.0 - 0.04 * maxOf(0, cue.distance - 2) - 0.08 * cue.lines).coerceAtLeast(0.0)
        }
    }

    fun nearest(text: String, words: Collection<String>, start: Int, end: Int): Evidence? = words.flatMap { word ->
        Regex("(?i)(?<![a-z0-9_])${word.trim().split(Regex("\\s+")).joinToString("$ws+") { Regex.escape(it) }}(?![a-z0-9_])").findAll(text).mapNotNull { hit ->
            if (word == "balance is" && Regex("(?i)\\bstatement$ws+$").containsMatchIn(text.substring(0, hit.range.first)))
                return@mapNotNull null
            val gap = when {
                hit.range.last < start -> text.substring(hit.range.last + 1, start)
                hit.range.first >= end -> text.substring(end, hit.range.first)
                else -> ""
            }
            val distance = tokens.findAll(gap).count()
            val lines = gap.count { it == '\n' }
            if (distance < 10 && lines <= 2) Evidence(word, distance, lines) else null
        }.toList()
    }.minWithOrNull(compareBy<Evidence> { it.distance }.thenBy { it.lines }.thenBy { it.word })

    fun find(text: String): List<Context> {
        val matches = money.findAll(text).toMutableList()
        for (pattern in listOf(bare, loanPaid, loanDue, compact)) for (match in pattern.findAll(text)) {
            if (matches.none { match.range.first <= it.range.last && match.range.last >= it.range.first }) matches += match
        }
        val words = tokens.findAll(text).toList()
        return matches.sortedBy { it.range.first }.map { match ->
            val first = words.indexOfFirst { it.range.last >= match.range.first }
            val last = words.indexOfLast { it.range.first <= match.range.last }
            var left = first
            var right = last
            while (left > 0 && first - left < 10 && text.substring(words[left - 1].range.first, match.range.first).count { it == '\n' } <= 2) left--
            while (right + 1 < words.size && right - last < 10 && text.substring(match.range.last + 1, words[right + 1].range.last + 1).count { it == '\n' } <= 2) right++
            val start = words[left].range.first
            val local = text.substring(start, words[right].range.last + 1)
            val a = match.range.first - start
            val b = match.range.last + 1 - start
            val cue = nearest(local, inbound + outbound + documents + bills + holds, a, b)
            val blocked = listOf(nearest(local, balances, a, b), nearest(local, noise, a, b)).any {
                it != null && (cue == null || it.distance < cue.distance || (it.distance == cue.distance && it.lines <= cue.lines))
            } || ((nearest(local, incomplete, a, b) != null || futureChargeInClause(local, a, b)) && transactionStatus(text) != "refund")
            Context(match, local, start, cue, blocked)
        }
    }

    private fun futureChargeInClause(text: String, start: Int, end: Int): Boolean {
        val sentenceStart = sentenceBreak.findAll(text.substring(0, start)).lastOrNull()?.range?.last?.plus(1) ?: 0
        val sentenceEnd = sentenceBreak.find(text, end)?.range?.first ?: text.length
        val sentence = text.substring(sentenceStart, sentenceEnd)
        val clauseStart = clauseBreak.findAll(sentence.substring(0, start - sentenceStart))
            .lastOrNull()?.range?.last?.plus(1)?.let { sentenceStart + it } ?: sentenceStart
        val clauseEnd = clauseBreak.find(sentence, end - sentenceStart)?.range?.first
            ?.let { sentenceStart + it } ?: sentenceEnd
        return futureCharge.containsMatchIn(text.substring(clauseStart, clauseEnd))
    }

    fun select(text: String): Context? {
        val candidates = find(text)
        val usable = candidates.filter { !it.blocked && it.cue != null }
        return (usable.ifEmpty { candidates }).minWithOrNull(compareBy<Context> { it.blocked }.thenBy { it.cue?.distance ?: 99 }.thenBy { it.cue?.lines ?: 0 })
    }
}
