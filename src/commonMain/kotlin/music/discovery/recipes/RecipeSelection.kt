package music.discovery.recipes

import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Parent
import music.discovery.Taxonomy

internal enum class SelectionMark { None, Some, All }

internal sealed interface CategoryAction {
    data class Toggle(
        val id: CategoryId,
    ) : CategoryAction

    data class ParentExcluded(
        val id: CategoryId,
    ) : CategoryAction
}

internal data class CategoryRow(
    val category: Category,
    val level: Int,
    val mark: SelectionMark,
    val action: CategoryAction,
)

internal class RecipeSelection(
    private val categories: List<Category>,
    val included: Set<CategoryId>,
    val excluded: Set<CategoryId>,
) {
    private val taxonomy = Taxonomy(categories)
    private val byId = categories.associateBy { it.id }
    private val children = categories.groupBy { it.parent }
    val selected = taxonomy.selected(included, excluded)
    val stale = taxonomy.stale(included + excluded)
    val rows: List<CategoryRow> get() = buildList { addTree() }

    fun toggle(id: CategoryId): RecipeSelection {
        val node = byId[id] ?: return this
        val excludedBy = blockingAncestor(node)
        return when (excludedBy) {
            is CategoryAction.ParentExcluded -> this
            is CategoryAction.Toggle -> checkedToggle(node)
        }
    }

    fun dropMissing(): RecipeSelection = RecipeSelection(categories, included - stale, excluded - stale)

    private fun checkedToggle(node: Category): RecipeSelection {
        val id = node.id
        val scope = taxonomy.subtree(id)
        return if (selected.containsAll(scope)) {
            RecipeSelection(categories, included - scope, (excluded - scope) + id)
        } else {
            RecipeSelection(categories, (included - scope) + id, excluded - scope)
        }
    }

    private fun MutableList<CategoryRow>.addTree() {
        val stack = ArrayDeque<Pair<Category, Int>>()
        children[Parent.Root].orEmpty().asReversed().forEach { stack.addLast(it to 0) }
        while (stack.isNotEmpty()) {
            val (category, level) = stack.removeLast()
            val scope = taxonomy.subtree(category.id)
            val mark =
                when {
                    selected.containsAll(scope) -> SelectionMark.All
                    scope.any { it in selected } -> SelectionMark.Some
                    else -> SelectionMark.None
                }
            add(CategoryRow(category, level, mark, blockingAncestor(category)))
            children[Parent.Child(category.id)].orEmpty().asReversed().forEach { stack.addLast(it to level + 1) }
        }
    }

    private fun blockingAncestor(category: Category): CategoryAction {
        var ancestor = category.parent
        while (ancestor is Parent.Child) {
            if (ancestor.id in excluded) return CategoryAction.ParentExcluded(ancestor.id)
            ancestor = byId.getValue(ancestor.id).parent
        }
        return CategoryAction.Toggle(category.id)
    }
}
