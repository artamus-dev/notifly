package ph.notifly.ui

import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.Todo
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.canAttach
import ph.notifly.domain.model.endedBy
import ph.notifly.domain.model.todoProgress
import ph.notifly.domain.repository.PlannerRepository
import ph.notifly.domain.repository.TransactionRepository

/** What a bulk mission assignment changed: the mission, the tagged row IDs, and how many selected rows stayed as they were. */
internal data class MissionAssignment(val mission: Todo, val assigned: List<Long>, val skipped: Int)

/**
 * Tags every eligible row among [ids] to mission [missionId] in one unit, rechecking each row and the mission inside the
 * repository transaction. Eligibility is [canAttach]: untagged expenses and transfers in the mission's window that it
 * doesn't already list. Rows tagged to another mission are skipped, never re-tagged.
 *
 * @throws IllegalArgumentException with a message for the user when the mission is gone or ended, or no row qualifies.
 */
internal suspend fun assignToMission(transactions: TransactionRepository, planner: PlannerRepository, missionId: Long,
                                     ids: Collection<Long>, today: LocalDate, zone: TimeZone): MissionAssignment =
    transactions.atomically {
        val mission = requireNotNull(planner.todo(missionId)) { "This mission no longer exists." }
        require(!mission.endedBy(today)) { "This mission has ended. Choose a current mission." }
        val current = ids.distinct().map { requireNotNull(transactions.byId(it)) { "A selected transaction no longer exists. Select again." } }
        // Progress over every row, so rows the mission already counts by category or account aren't tagged needlessly.
        val progress = todoProgress(mission, transactions.observeAll().first(), emptyList(), today, zone)
        val eligible = current.filter { progress.canAttach(it, zone) }
        require(eligible.isNotEmpty()) {
            if (current.size == 1) "This transaction can't join this mission. Only untagged expenses and transfers in its period qualify."
            else "None of these transactions can join this mission. Only untagged expenses and transfers in its period qualify."
        }
        eligible.forEach { transactions.upsert(it.copy(todoId = mission.id)) }
        MissionAssignment(mission, eligible.map { it.id }, current.size - eligible.size)
    }

/**
 * Removes the mission tag from every row among [ids] tagged to [missionId], or to any mission when it is null, in one
 * unit. Returns the rows as they were, so Undo can put each tag back. Rows the mission counts by category or account
 * keep counting; only the explicit tag goes.
 *
 * @throws IllegalArgumentException with a message for the user when no selected row carries a matching tag.
 */
internal suspend fun unassignFromMission(transactions: TransactionRepository, ids: Collection<Long>,
                                         missionId: Long? = null): List<Transaction> =
    transactions.atomically {
        val tagged = ids.distinct().mapNotNull { transactions.byId(it) }
            .filter { it.todoId != null && (missionId == null || it.todoId == missionId) }
        require(tagged.isNotEmpty()) {
            if (ids.size == 1) "This transaction isn't assigned to a mission." else "None of these transactions are assigned to a mission."
        }
        tagged.forEach { transactions.upsert(it.copy(todoId = null)) }
        tagged
    }

/** Puts back tags [unassignFromMission] removed, skipping rows deleted or re-tagged since. */
internal suspend fun restoreMissionTags(transactions: TransactionRepository, previous: List<Transaction>) =
    transactions.atomically {
        previous.forEach { before ->
            val now = transactions.byId(before.id) ?: return@forEach
            if (now.todoId == null) transactions.upsert(now.copy(todoId = before.todoId))
        }
    }

/** Snackbar text for an assignment, naming rows left out so a partial result never reads as complete. */
internal fun MissionAssignment.message(): String =
    "${transactionCount(assigned.size)} assigned to ${mission.title}" + if (skipped > 0) "; $skipped not eligible" else ""
