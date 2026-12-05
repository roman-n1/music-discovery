package music.discovery.recipes

import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Parent
import kotlin.test.Test
import kotlin.test.assertEquals

private val pop = CategoryId("field-pop")
private val dance = CategoryId("dance")
private val vocal = CategoryId("vocal")
private val old = CategoryId("obsolete")
private val edition =
    listOf(
        Category(pop, Parent.Root, "Pop"),
        Category(dance, Parent.Child(pop), "Dance"),
        Category(vocal, Parent.Child(pop), "Vocal"),
    )

class RecipeSelectionTest {
    @Test
    fun deselectingInheritedChildMakesParentPartialAndPreservesItsSibling() {
        val initial = RecipeSelection(edition, setOf(pop), emptySet())
        assertEquals(listOf(SelectionMark.All, SelectionMark.All, SelectionMark.All), initial.rows.map { it.mark })
        val summary = initial.toggle(dance)
        assertEquals(listOf(SelectionMark.Some, SelectionMark.None, SelectionMark.All), summary.rows.map { it.mark })
        assertEquals(setOf(pop, vocal), summary.selected)
        assertEquals(setOf(dance), summary.excluded)
        assertEquals(setOf(pop, dance, vocal), summary.toggle(dance).selected)
    }

    @Test
    fun ancestorExclusionIsNotSilentlyOverriddenAndStaleIdsNeedExplicitRemoval() {
        val initial = RecipeSelection(edition, setOf(old, pop), setOf(pop))
        val row = initial.rows.single { it.category.id == dance }
        assertEquals(CategoryAction.ParentExcluded(pop), row.action)
        assertEquals(emptySet(), initial.toggle(dance).selected)
        assertEquals(setOf(old), initial.stale)
        assertEquals(setOf(old), initial.toggle(pop).stale)
        assertEquals(emptySet(), initial.dropMissing().stale)
    }
}
