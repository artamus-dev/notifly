package ph.notifly.ui

import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.GoalStatus
import ph.notifly.domain.model.milestoneCrossed

enum class CelebrationSize { BIG, SMALL }

/** One celebration moment; [amountMinor] is shown only when amounts are visible. */
data class Celebration(val key: String, val size: CelebrationSize, val title: String, val detail: String, val amountMinor: Long? = null, val route: String? = null)

/** What the detector remembers between emissions. */
data class CelebrationSnapshot(
    val goals: Map<Long, GoalMark>,
    val debts: Map<Long, DebtMark>,
    val knownGoalIds: Set<Long> = goals.keys,
    val pendingGoalRestorations: Map<Long, Long> = emptyMap(),
)
data class GoalMark(val name: String, val savedMinor: Long, val targetMinor: Long)
data class DebtMark(val name: String, val paidOff: Boolean, val direction: DebtDirection, val paidMinor: Long)

fun celebrationSnapshot(goals: List<GoalStatus>, debts: List<DebtStatus>): CelebrationSnapshot =
    CelebrationSnapshot(
        goals = goals.filter { it.goal.archivedAt == null }
            .associate { it.goal.id to GoalMark(it.goal.name, it.savedMinor, it.goal.targetMinor) },
        knownGoalIds = goals.mapTo(mutableSetOf()) { it.goal.id },
        // A debt closed early with a balance left has no honest "amount paid off", so its mark carries none.
        debts = debts.associate { it.debt.id to DebtMark(it.debt.name, it.paidOff && !it.debt.billedToCard, it.debt.direction, if (it.remainingMinor <= 0 && !it.debt.billedToCard) it.paidMinor else 0) },
    )

const val CELEBRATION_BULK_LIMIT = 3

/**
 * Celebrations for changes between two snapshots. A null [before] is the first emission after launch and seeds the
 * baseline silently; more than [CELEBRATION_BULK_LIMIT] changes at once (a restore or bulk edit) are also skipped.
 */
fun celebrationsBetween(before: CelebrationSnapshot?, after: CelebrationSnapshot): List<Celebration> {
    if (before == null) return emptyList()
    val out = mutableListOf<Celebration>()
    for ((id, now) in after.goals) {
        val target = now.targetMinor
        // A goal created with "Already set aside" at or above its target arrives reached, with no earlier mark.
        val was = before.goals[id] ?: GoalMark(now.name, 0, target)
        if (id !in before.goals && id in before.knownGoalIds) continue
        if (was.savedMinor < target && now.savedMinor >= target) {
            out += Celebration("goal-reached:$id", CelebrationSize.BIG, "You did it.", "${now.name} is fully set aside.", target, "goal/$id")
        } else {
            if (id in before.goals) milestoneCrossed(was.savedMinor, now.savedMinor, target)?.let { m ->
                out += Celebration("goal-$m:$id", CelebrationSize.SMALL, "$m% there", "${now.name} is $m% set aside.", route = "goal/$id")
            }
        }
    }
    for ((id, now) in after.debts) {
        val was = before.debts[id] ?: continue
        if (was.paidOff || !now.paidOff) continue
        out += when (now.direction) {
            DebtDirection.I_OWE -> Celebration("debt-paid:$id", CelebrationSize.BIG, "Paid off.", "${now.name} is paid off.", now.paidMinor.takeIf { it > 0 }, "debt/$id")
            DebtDirection.OWED_TO_ME -> Celebration("debt-paid:$id", CelebrationSize.SMALL, "Paid back", "${now.name} is paid back in full.", route = "debt/$id")
        }
    }
    if (out.size > CELEBRATION_BULK_LIMIT) return emptyList()
    return out.sortedBy { it.size }
}

fun nextCelebrationState(before: CelebrationSnapshot?, after: CelebrationSnapshot): Pair<CelebrationSnapshot, List<Celebration>> {
    val pending = before?.pendingGoalRestorations.orEmpty() + before?.goals.orEmpty()
        .filter { (id, mark) -> id !in after.goals && mark.savedMinor >= mark.targetMinor }
        .mapValues { (_, mark) -> mark.savedMinor }
    val stillPending = pending.filter { (id, savedMinor) -> after.goals[id]?.savedMinor?.let { it < savedMinor } ?: (id !in after.goals) }
    val current = after.copy(
        knownGoalIds = before?.knownGoalIds.orEmpty() + after.knownGoalIds,
        pendingGoalRestorations = stillPending,
    )
    val celebrations = celebrationsBetween(before, current).filterNot { celebration ->
        before?.pendingGoalRestorations?.keys?.any { celebration.key.endsWith(":$it") && celebration.key.startsWith("goal-") } == true
    }
    return current to celebrations
}
