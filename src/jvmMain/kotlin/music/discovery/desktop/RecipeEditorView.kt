package music.discovery.desktop

import actron.core.Action
import androidx.compose.ui.state.ToggleableState
import music.discovery.Grouping
import music.discovery.Limit
import music.discovery.MAX_TOP_TRACKS
import music.discovery.recipes.CategoryAction
import music.discovery.recipes.CategoryRow
import music.discovery.recipes.SelectionMark

internal sealed interface RecipeEditorView {
    data class Message(
        val detail: String,
        val buttons: List<RecipeControl> = emptyList(),
    ) : RecipeEditorView

    data class Draft(
        val detail: String,
        val title: String,
        val hints: List<String>,
        val buttons: List<RecipeControl>,
        val rows: List<RecipeRowView>,
    ) : RecipeEditorView
}

internal data class RecipeControl(
    val caption: String,
    val action: Action,
)

internal data class RecipeRowView(
    val label: String,
    val indent: Int,
    val state: ToggleableState,
    val availability: CategoryAction,
)

private val open = RecipeControl(desktopText("recipeChoose"), EditorAction.Open)
private val save = RecipeControl(desktopText("recipeSave"), EditorAction.Save)

internal fun EditorPhase.toRecipeView(): RecipeEditorView =
    when (this) {
        is EditorPhase.Running -> RecipeEditorView.Message(desktopText("recipeWorking"))
        is EditorPhase.Ready -> content.toView()
    }

private fun EditorContent.toView(): RecipeEditorView =
    when (this) {
        EditorContent.Empty -> {
            RecipeEditorView.Message(desktopText("recipeIntro"), listOf(open))
        }

        is EditorContent.Draft -> {
            value.view(notice.message())
        }

        is EditorContent.Failed -> {
            val message = problem.message()
            when (val current = previous) {
                is EditorContent.Draft -> current.value.view(message)
                else -> RecipeEditorView.Message(message, listOf(open))
            }
        }
    }

private fun RecipeDraft.view(detail: String): RecipeEditorView.Draft {
    val selection = selection
    val stale = selection.stale
    val counts = desktopText("recipeSelectionCount", selection.selected.size, archive.snapshot.categories.size)
    val warnings =
        if (stale.isEmpty()) {
            emptyList()
        } else {
            listOf(desktopText("recipeMissing", stale.joinToString { it.value }))
        }
    val source = desktopText("recipeSource", archive.snapshot.edition.id, archive.sourceUrl)
    val hints = listOf(source, counts) + warnings
    val buttons = controls(stale.isNotEmpty())
    val rows = selection.rows.map { it.toView() }
    return RecipeEditorView.Draft(detail, title, hints, buttons, rows)
}

private fun RecipeDraft.controls(hasMissing: Boolean): List<RecipeControl> =
    buildList {
        add(open)
        if (hasMissing) add(RecipeControl(desktopText("recipeDropMissing"), RecipeEdit.DropMissing))
        if (canSave()) add(save)
        if (recipe.topN > 1) {
            add(RecipeControl(desktopText("recipeReduceTop", recipe.topN), RecipeEdit.Top(recipe.topN - 1)))
        }
        if (recipe.topN < MAX_TOP_TRACKS) {
            add(RecipeControl(desktopText("recipeRaiseTop", recipe.topN), RecipeEdit.Top(recipe.topN + 1)))
        }
        val next = Grouping.entries[(recipe.grouping.ordinal + 1) % Grouping.entries.size]
        val current = desktopText(recipe.grouping.label())
        add(RecipeControl(desktopText("recipeGroup", current), RecipeEdit.Group(next)))
        add(nextLimit(recipe.limit))
    }

private fun nextLimit(current: Limit): RecipeControl {
    val caps = listOf(Limit.Unlimited, Limit.Maximum(50), Limit.Maximum(100), Limit.Maximum(200), Limit.Maximum(500))
    val next = caps[(caps.indexOf(current) + 1) % caps.size]
    val label =
        when (current) {
            Limit.Unlimited -> desktopText("recipeNoCap")
            is Limit.Maximum -> desktopText("recipeCap", current.count)
        }
    return RecipeControl(label, RecipeEdit.Cap(next))
}

private fun CategoryRow.toView() =
    RecipeRowView(
        category.label,
        level,
        when (mark) {
            SelectionMark.None -> ToggleableState.Off
            SelectionMark.Some -> ToggleableState.Indeterminate
            SelectionMark.All -> ToggleableState.On
        },
        action,
    )

private fun RecipeNotice.message(): String =
    when (this) {
        RecipeNotice.Imported -> desktopText("recipeImported")
        RecipeNotice.Saved -> desktopText("recipeSaved")
        RecipeNotice.Edited -> desktopText("recipeUnsaved")
    }

private fun RecipeProblem.message(): String =
    when (this) {
        RecipeProblem.InvalidArchive -> desktopText("recipeInvalid")
        RecipeProblem.IncompleteArchive -> desktopText("recipeIncomplete")
        RecipeProblem.FileUnavailable -> desktopText("recipeFileUnavailable")
        RecipeProblem.StorageUnavailable -> desktopText("recipeStorage")
        RecipeProblem.CorruptRecipe -> desktopText("recipeCorrupt")
    }

private fun Grouping.label(): String =
    when (this) {
        Grouping.SINGLE -> "recipeSingle"
        Grouping.GENRE -> "recipeGenre"
        Grouping.CATEGORY -> "recipeCategory"
        Grouping.ARTIST -> "recipeArtist"
    }
