package music.discovery.desktop

import actron.core.Action
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.ScreenStateBuilder
import actron.statechart.machine.screenMachine
import music.discovery.Playlist
import music.discovery.PlaylistPlan
import java.util.UUID

internal enum class RecipeNotice { Imported, Saved, Edited }

internal sealed interface EditorContent {
    data object Empty : EditorContent

    data class Draft(
        val value: RecipeDraft,
        val notice: RecipeNotice,
    ) : EditorContent

    data class AwardPreview(
        val plan: PlaylistPlan,
        val previous: EditorContent,
        val export: FileOutcome = FileOutcome.NoSelection,
        val spotifyDraftTitle: String? = null,
    ) : EditorContent

    data class AwardMessage(
        val notice: AwardNotice,
        val previous: EditorContent,
    ) : EditorContent

    data class Failed(
        val problem: RecipeProblem,
        val previous: EditorContent,
    ) : EditorContent
}

internal sealed interface RecipeWork {
    data object Open : RecipeWork

    data class Award(
        val request: AwardRequest,
    ) : RecipeWork

    data object CancelAward : RecipeWork

    data class StageSpotify(
        val playlist: Playlist,
    ) : RecipeWork

    data class SaveZip(
        val review: EditorContent.AwardPreview,
    ) : RecipeWork

    data class Save(
        val draft: RecipeDraft,
    ) : RecipeWork
}

internal sealed interface EditorPhase {
    data class Ready(
        val content: EditorContent = EditorContent.Empty,
    ) : EditorPhase

    data class Consent(
        val request: AwardRequest,
        val previous: EditorContent,
    ) : EditorPhase

    data class Running(
        val work: RecipeWork,
        val previous: EditorContent,
        val id: UUID = UUID.randomUUID(),
    ) : EditorPhase
}

internal data class StageAwardGroup(
    val index: Int,
) : Action

internal sealed interface EditorAction : Action {
    data object Open : EditorAction

    data object Save : EditorAction

    data class Completed(
        val id: UUID,
        val content: EditorContent,
    ) : EditorAction
}

internal fun recipeEditorMachine(
    file: RecipeArchiveFile,
    library: RecipeLibrary,
    online: RecipeOnline = RecipeOnline.Disabled,
    draftShelf: SpotifyAwardDraftShelf? = null,
) = screenMachine<EditorPhase, Action, Nothing>(
    id = DefinitionId("desktop-award-recipes"),
    version = DefinitionVersion("1"),
    initial = EditorPhase.Ready(),
) {
    state<EditorPhase.Ready> {
        awardActions(online)
        spotifyDraftActions(draftShelf)
        on<EditorAction.Open> {
            target { EditorPhase.Running(RecipeWork.Open, (state as EditorPhase.Ready).content.activeContent()) }
        }
        on<RecipeEdit> {
            guard { (state as EditorPhase.Ready).content.activeContent() is EditorContent.Draft }
            target { action ->
                val draft = (state as EditorPhase.Ready).content.requireDraft()
                EditorPhase.Ready(EditorContent.Draft(draft.edit(action), RecipeNotice.Edited))
            }
        }
        on<EditorAction.Save> {
            guard { (state as EditorPhase.Ready).content.savable() }
            target {
                val content = (state as EditorPhase.Ready).content.activeContent()
                EditorPhase.Running(RecipeWork.Save(content.requireDraft()), content)
            }
        }
    }
    state<EditorPhase.Consent> {
        on<AwardAction.Approve> {
            target {
                val consent = state as EditorPhase.Consent
                EditorPhase.Running(RecipeWork.Award(consent.request), consent.previous)
            }
        }
        on<AwardAction.Back> {
            target { EditorPhase.Ready((state as EditorPhase.Consent).previous) }
        }
    }
    state<EditorPhase.Running> {
        onEnter {
            val current = state as EditorPhase.Running
            val result =
                when (val work = current.work) {
                    RecipeWork.Open -> openArchive(file, library, current.previous)
                    is RecipeWork.Save -> persistRecipe(library, work.draft)
                    is RecipeWork.StageSpotify -> stageSpotify(draftShelf, work.playlist, current.previous)
                    else -> online.runAward(work, current.previous)
                }
            dispatch(EditorAction.Completed(current.id, result))
        }
        on<EditorAction.Completed> {
            guard { action -> (state as EditorPhase.Running).id == action.id }
            target { action -> EditorPhase.Ready(action.content) }
        }
        on<AwardAction.Cancel> {
            guard { (state as EditorPhase.Running).work is RecipeWork.Award }
            target { EditorPhase.Running(RecipeWork.CancelAward, (state as EditorPhase.Running).previous) }
        }
    }
}

private fun ScreenStateBuilder<EditorPhase, Action, Nothing>.awardActions(online: RecipeOnline) {
    on<AwardAction.Prepare> {
        guard { online is RecipeOnline.Available && (state as EditorPhase.Ready).content.savable() }
        target {
            val previous = (state as EditorPhase.Ready).content.activeContent()
            EditorPhase.Consent(AwardRequest.New(previous.requireDraft().proposal()), previous)
        }
    }
    on<AwardAction.Resume> {
        guard { online is RecipeOnline.Available }
        target { EditorPhase.Consent(AwardRequest.Resume, (state as EditorPhase.Ready).content.activeContent()) }
    }
    on<AwardAction.Save> {
        guard { (state as EditorPhase.Ready).content.exportable(partial = false) }
        target {
            val content = (state as EditorPhase.Ready).content.preview()
            EditorPhase.Running(RecipeWork.SaveZip(content), content)
        }
    }
    on<AwardAction.SavePartial> {
        guard { (state as EditorPhase.Ready).content.exportable(partial = true) }
        target {
            val content = (state as EditorPhase.Ready).content.preview()
            EditorPhase.Running(RecipeWork.SaveZip(content), content)
        }
    }
    on<AwardAction.Back> {
        guard { (state as EditorPhase.Ready).content is EditorContent.AwardPreview }
        target { EditorPhase.Ready((state as EditorPhase.Ready).content.preview().previous) }
    }
}

private fun EditorContent.activeContent(): EditorContent =
    when (this) {
        is EditorContent.Failed -> previous
        is EditorContent.AwardMessage -> previous
        else -> this
    }

private fun EditorContent.requireDraft(): RecipeDraft = (activeContent() as EditorContent.Draft).value

private fun EditorContent.savable(): Boolean = (activeContent() as? EditorContent.Draft)?.value?.canSave() == true

private suspend fun openArchive(
    file: RecipeArchiveFile,
    library: RecipeLibrary,
    previous: EditorContent,
): EditorContent =
    when (val selected = file.choose()) {
        RecipeLoad.Cancelled -> {
            previous
        }

        is RecipeLoad.Failed -> {
            EditorContent.Failed(selected.problem, previous)
        }

        is RecipeLoad.Ready -> {
            restoreDraft(selected, library, previous)
        }
    }

private suspend fun restoreDraft(
    loaded: RecipeLoad.Ready,
    library: RecipeLibrary,
    previous: EditorContent,
): EditorContent {
    val archive = loaded.archive
    val edition = archive.snapshot.edition
    return when (previous) {
        is EditorContent.Draft -> {
            val current = previous.value
            val updated = current.copy(archive = archive, recipe = current.recipe.copy(edition = edition))
            EditorContent.Draft(updated, RecipeNotice.Imported)
        }

        else -> {
            when (val saved = library.previous()) {
                SavedRecipe.Absent -> openDraft(RecipeDraft(archive, newRecipe(archive.snapshot)))
                is SavedRecipe.Existing -> openDraft(RecipeDraft(archive, saved.value.copy(edition = edition)))
                is SavedRecipe.Failed -> EditorContent.Failed(saved.problem, previous)
            }
        }
    }
}

private fun openDraft(draft: RecipeDraft): EditorContent.Draft = EditorContent.Draft(draft, RecipeNotice.Imported)

private suspend fun persistRecipe(
    library: RecipeLibrary,
    draft: RecipeDraft,
): EditorContent {
    val edited = EditorContent.Draft(draft, RecipeNotice.Edited)
    return when (library.save(draft.storedRecipe())) {
        RecipeWrite.Saved -> EditorContent.Draft(draft, RecipeNotice.Saved)
        RecipeWrite.Failed -> EditorContent.Failed(RecipeProblem.StorageUnavailable, edited)
    }
}
