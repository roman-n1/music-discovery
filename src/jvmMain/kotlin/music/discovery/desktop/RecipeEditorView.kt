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

    data class Overview(
        val detail: String,
        val lines: List<String>,
        val buttons: List<RecipeControl>,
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

internal fun EditorPhase.toRecipeView(
    online: RecipeOnline,
    canStageSpotify: Boolean = false,
): RecipeEditorView =
    when (this) {
        is EditorPhase.Consent -> awardConsentView(request)
        is EditorPhase.Running -> inProgressView(work)
        is EditorPhase.Ready -> content.toView(online, canStageSpotify)
    }

private fun EditorContent.toView(
    online: RecipeOnline,
    canStageSpotify: Boolean,
): RecipeEditorView =
    when (this) {
        EditorContent.Empty -> RecipeEditorView.Message(desktopText("recipeIntro"), archiveButtons(online))
        is EditorContent.Draft -> value.view(notice.message(), online)
        is EditorContent.AwardPreview -> awardPreviewView(this, canStageSpotify)
        is EditorContent.AwardMessage -> noticeView(awardNoticeText(notice), previous, online)
        is EditorContent.Failed -> noticeView(problem.message(), previous, online)
    }

private fun noticeView(
    message: String,
    previous: EditorContent,
    online: RecipeOnline,
): RecipeEditorView =
    when (previous) {
        is EditorContent.Draft -> previous.value.view(message, online)
        else -> RecipeEditorView.Message(message, archiveButtons(online))
    }

private fun archiveButtons(online: RecipeOnline): List<RecipeControl> =
    if (online is RecipeOnline.Available) {
        listOf(open, RecipeControl(desktopText("awardResume"), AwardAction.Resume))
    } else {
        listOf(open)
    }

private fun RecipeDraft.view(
    detail: String,
    online: RecipeOnline,
): RecipeEditorView.Draft {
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
    val buttons = controls(stale.isNotEmpty(), online)
    val rows = selection.rows.map { it.toView() }
    return RecipeEditorView.Draft(detail, title, hints, buttons, rows)
}

private fun RecipeDraft.controls(
    hasMissing: Boolean,
    online: RecipeOnline,
): List<RecipeControl> =
    buildList {
        addAll(archiveButtons(online))
        if (online is RecipeOnline.Available && canSave()) {
            add(RecipeControl(desktopText("awardPrepare"), AwardAction.Prepare))
        }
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
