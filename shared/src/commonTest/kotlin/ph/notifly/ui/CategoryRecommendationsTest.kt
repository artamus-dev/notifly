package ph.notifly.ui

import ph.notifly.domain.model.Category
import ph.notifly.domain.model.TransactionType
import kotlin.test.Test
import kotlin.test.assertEquals

class CategoryRecommendationsTest {
    private fun category(id: Long, name: String, parent: Long? = null) =
        Category(id, name, TransactionType.EXPENSE, parentId = parent)

    @Test fun stableFallbackTiesAndHierarchy() {
        val rows = listOf(category(1, "Zebra"), category(2, "Alpha"), category(3, "Child Z", 1), category(4, "Child A", 1))
        assertEquals(listOf(2L, 1L, 4L, 3L), rows.recommended(emptyMap()).map { it.id })
        val counts = mapOf(1L to 2L, 2L to 2L, 3L to 9L)
        assertEquals(listOf(2L, 1L, 3L, 4L), rows.recommended(counts).map { it.id })
        assertEquals(listOf(1L, 4L, 3L, 2L), rows.recommended(mapOf(1L to 3L)).map { it.id })
        repeat(5) { rows.recommended(counts) }
        assertEquals(mapOf(1L to 2L, 2L to 2L, 3L to 9L), counts)
    }

    @Test fun suggestionIsOnlyTheMostChosenCategory() {
        val rows = listOf(category(1, "Food"), category(2, "Shopping"), category(3, "Bills"))
        assertEquals(null, rows.topSuggestion(emptyMap()))
        assertEquals(1L, rows.topSuggestion(mapOf(1L to 4L, 2L to 2L))?.id)
        assertEquals(3L, rows.topSuggestion(mapOf(1L to 2L, 3L to 2L))?.id)
        assertEquals(null, rows.filterNot { it.id == 1L }.topSuggestion(mapOf(1L to 4L)))
    }

    @Test fun emptyHistoryDeletedAndArchivedCategoriesCannotAddOptions() {
        assertEquals(emptyList(), emptyList<Category>().recommended(mapOf(99L to 100L)))
        val active = listOf(category(1, "Orphan", 99), category(2, "Alpha"))
        assertEquals(listOf(2L, 1L), active.recommended(mapOf(99L to 100L)).map { it.id })
        val rows = active + category(99, "Archived").copy(archived = true)
        assertEquals(active.recommended(emptyMap()), rows.filterNot { it.archived }.recommended(mapOf(99L to 100L)))
    }
}
