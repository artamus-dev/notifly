package ph.notifly.ui

import androidx.compose.runtime.staticCompositionLocalOf
import ph.notifly.domain.model.Category

internal val LocalCategoryChoices = staticCompositionLocalOf<Map<Long, Long>> { emptyMap() }

/** Rank siblings, keeping children beside their parent, including orphaned children. */
internal fun List<Category>.recommended(counts: Map<Long, Long>): List<Category> {
    val ids = mapTo(HashSet()) { it.id }
    val children = filter { it.parentId in ids }.groupBy { it.parentId }
    val order = compareByDescending<Category> { counts[it.id] ?: 0L }
        .thenBy { it.name.lowercase() }.thenBy { it.name }.thenBy { it.id }
    return filter { it.parentId !in ids }.sortedWith(order).flatMap {
        listOf(it) + children[it.id].orEmpty().sortedWith(order)
    }
}

/** The most-chosen category; callers hide it when it is already the value, so a runner-up never replaces it. */
internal fun List<Category>.topSuggestion(counts: Map<Long, Long>): Category? = filter { (counts[it.id] ?: 0L) > 0 }
    .maxWithOrNull(compareBy<Category> { counts[it.id] ?: 0L }.thenByDescending { it.name.lowercase() })
