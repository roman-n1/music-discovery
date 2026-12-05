package music.discovery.desktop

import actron.core.Action
import music.discovery.CategoryId
import music.discovery.Grouping
import music.discovery.Limit
import music.discovery.MAX_TOP_TRACKS
import music.discovery.Metric
import music.discovery.Parent
import music.discovery.Recipe
import music.discovery.Snapshot
import music.discovery.WeightedMetric
import music.discovery.provider.SnapshotImport
import music.discovery.recipes.RecipeSelection

internal data class RecipeDraft(
    val archive: SnapshotImport.Complete,
    val recipe: Recipe,
    val title: String = recipe.titlePrefix,
) {
    val selection: RecipeSelection
        get() = RecipeSelection(archive.snapshot.categories, recipe.selected, recipe.excluded)

    fun canSave(): Boolean = title.isNotBlank() && selection.stale.isEmpty() && selection.selected.isNotEmpty()

    fun storedRecipe(): Recipe = recipe.copy(titlePrefix = title.trim())

    fun edit(action: RecipeEdit): RecipeDraft =
        when (action) {
            is RecipeEdit.Toggle -> withSelection(selection.toggle(action.id))
            RecipeEdit.DropMissing -> withSelection(selection.dropMissing())
            is RecipeEdit.Title -> copy(title = action.text)
            is RecipeEdit.Top -> copy(recipe = recipe.copy(topN = action.count.coerceIn(1, MAX_TOP_TRACKS)))
            is RecipeEdit.Group -> copy(recipe = recipe.copy(grouping = action.grouping))
            is RecipeEdit.Cap -> copy(recipe = recipe.copy(limit = action.limit))
        }

    private fun withSelection(modified: RecipeSelection): RecipeDraft =
        copy(recipe = recipe.copy(selected = modified.included, excluded = modified.excluded))
}

internal sealed interface RecipeEdit : Action {
    data class Toggle(
        val id: CategoryId,
    ) : RecipeEdit

    data object DropMissing : RecipeEdit

    data class Title(
        val text: String,
    ) : RecipeEdit

    data class Top(
        val count: Int,
    ) : RecipeEdit

    data class Group(
        val grouping: Grouping,
    ) : RecipeEdit

    data class Cap(
        val limit: Limit,
    ) : RecipeEdit
}

internal fun newRecipe(snapshot: Snapshot): Recipe {
    val edition = snapshot.edition
    return Recipe(
        edition = edition,
        titlePrefix = "${edition.source} ${edition.id}",
        selected = snapshot.categories.filter { it.parent == Parent.Root }.mapTo(mutableSetOf()) { it.id },
        metrics = listOf(WeightedMetric(Metric("last.fm", "global-playcount"))),
    )
}
