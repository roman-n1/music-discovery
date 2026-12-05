package music.discovery.desktop

import actron.core.Action
import music.discovery.PlaylistPlan
import music.discovery.awards.AwardRunInput
import music.discovery.awards.AwardRunResult
import music.discovery.awards.AwardRunWorker

internal sealed interface RecipeOnline {
    data object Disabled : RecipeOnline

    data class Available(
        val worker: AwardRunWorker,
        val files: AwardZipFile,
    ) : RecipeOnline
}

internal sealed interface AwardRequest {
    data class New(
        val input: AwardRunInput,
    ) : AwardRequest

    data object Resume : AwardRequest
}

internal sealed interface AwardAction : Action {
    data object Prepare : AwardAction

    data object Resume : AwardAction

    data object Approve : AwardAction

    data object Back : AwardAction

    data object Cancel : AwardAction

    data object Save : AwardAction

    data object SavePartial : AwardAction
}

internal enum class AwardNotice {
    MissingConnection,
    Locked,
    Unavailable,
    NoSavedInput,
    Busy,
    Cancelled,
}

internal fun RecipeDraft.proposal(): AwardRunInput = AwardRunInput(archive.snapshot, storedRecipe(), archive.sourceUrl)

internal suspend fun RecipeOnline.runAward(
    work: RecipeWork,
    previous: EditorContent,
): EditorContent =
    if (this is RecipeOnline.Available) {
        when (work) {
            is RecipeWork.Award -> {
                val result =
                    when (val request = work.request) {
                        is AwardRequest.New -> worker.start(request.input)
                        AwardRequest.Resume -> worker.resume()
                    }
                result.content(previous)
            }

            RecipeWork.CancelAward -> {
                worker.cancel()
                EditorContent.AwardMessage(AwardNotice.Cancelled, previous)
            }

            is RecipeWork.SaveZip -> {
                work.review.copy(export = files.save(work.review.plan))
            }

            else -> {
                previous
            }
        }
    } else {
        EditorContent.AwardMessage(AwardNotice.Unavailable, previous)
    }

private fun AwardRunResult.content(previous: EditorContent): EditorContent =
    when (this) {
        is AwardRunResult.Ready -> EditorContent.AwardPreview(plan, previous)
        AwardRunResult.MissingConnection -> previous.message(AwardNotice.MissingConnection)
        AwardRunResult.LockedConnection -> previous.message(AwardNotice.Locked)
        AwardRunResult.Unavailable -> previous.message(AwardNotice.Unavailable)
        AwardRunResult.NoSavedInput -> previous.message(AwardNotice.NoSavedInput)
        AwardRunResult.Busy -> previous.message(AwardNotice.Busy)
        AwardRunResult.Cancelled -> previous.message(AwardNotice.Cancelled)
    }

private fun EditorContent.message(notice: AwardNotice) = EditorContent.AwardMessage(notice, this)

internal fun EditorContent.preview(): EditorContent.AwardPreview = this as EditorContent.AwardPreview

internal fun EditorContent.exportable(partial: Boolean): Boolean =
    this is EditorContent.AwardPreview && plan.partial == partial && plan.hasOnlineEvidence()

internal fun PlaylistPlan.summary(): String {
    val playlists = playlists.size
    return desktopText("awardSummary", entryCount, playlists, unresolvedCount)
}

internal fun PlaylistPlan.hasOnlineEvidence(): Boolean =
    playlists.any { list -> list.tracks.any { pick -> pick.evidence.any { it.observations.isNotEmpty() } } }
