package music.discovery.desktop

import actron.core.Action
import actron.decompose.retainedMachine
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.screenMachine
import com.arkivanov.decompose.ComponentContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import music.discovery.provider.spotify.AppendInput
import music.discovery.provider.spotify.AppendInputResult
import music.discovery.provider.spotify.AppendPause
import music.discovery.provider.spotify.AppendPreview
import music.discovery.provider.spotify.BlockedReason
import music.discovery.provider.spotify.PlaylistTarget
import music.discovery.provider.spotify.SpotifyExportStatus
import music.discovery.provider.spotify.parseAppendInput
import music.discovery.provider.spotify.validPlaylistId

internal sealed interface SpotifyAppendPage {
    data class Enter(
        val error: AppendInputResult? = null,
    ) : SpotifyAppendPage

    data class Looking(
        val input: AppendInput,
    ) : SpotifyAppendPage

    data class Review(
        val result: SpotifyAppendPreviewResult,
    ) : SpotifyAppendPage

    data class Writing(
        val command: AppendCommand,
    ) : SpotifyAppendPage

    data class Finished(
        val result: SpotifyAppendResult,
    ) : SpotifyAppendPage
}

internal data class PreviewAppend(
    val result: AppendInputResult,
) : Action

internal fun previewRequest(
    playlist: String,
    tracks: String,
): PreviewAppend = PreviewAppend(parseAppendInput(playlist, tracks))

internal data class ResumeAppend(
    val playlist: String,
) : Action

internal data object ApproveAppend : Action

internal data object EditAppend : Action

internal data object RefreshAuthorizedAppend : Action

private data class AppendPreviewed(
    val result: SpotifyAppendPreviewResult,
) : Action

private data class AppendFinished(
    val result: SpotifyAppendResult,
) : Action

internal sealed interface AppendCommand {
    data class Start(
        val proposal: AppendPreview.Proposed,
    ) : AppendCommand

    data class Resume(
        val playlist: String,
    ) : AppendCommand

    data class Refresh(
        val target: PlaylistTarget,
    ) : AppendCommand
}

internal fun spotifyAppendMachine(
    actions: SpotifyAppendActions,
    writes: CoroutineScope,
) = screenMachine<SpotifyAppendPage, Action, Nothing>(
    id = DefinitionId("desktop-spotify-append"),
    version = DefinitionVersion("1"),
    initial = SpotifyAppendPage.Enter(),
) {
    state<SpotifyAppendPage.Enter> {
        on<PreviewAppend> {
            guard { it.result is AppendInputResult.Valid }
            target { SpotifyAppendPage.Looking((it.result as AppendInputResult.Valid).input) }
        }
        on<PreviewAppend> {
            guard { it.result !is AppendInputResult.Valid }
            target { SpotifyAppendPage.Enter(it.result) }
        }
        on<ResumeAppend> {
            guard { validPlaylistId(it.playlist.trim()) }
            target { SpotifyAppendPage.Writing(AppendCommand.Resume(it.playlist.trim())) }
        }
        on<ResumeAppend> {
            guard { !validPlaylistId(it.playlist.trim()) }
            target { SpotifyAppendPage.Enter(AppendInputResult.InvalidPlaylist) }
        }
    }
    state<SpotifyAppendPage.Looking> {
        onEnter {
            val job = state as SpotifyAppendPage.Looking
            dispatch(AppendPreviewed(actions.preview(job.input)))
        }
        on<AppendPreviewed> { target { SpotifyAppendPage.Review(it.result) } }
    }
    state<SpotifyAppendPage.Review> {
        on<EditAppend> { target { SpotifyAppendPage.Enter() } }
        on<ApproveAppend> {
            guard { (state as SpotifyAppendPage.Review).proposal != null }
            target {
                val reviewed = requireNotNull((state as SpotifyAppendPage.Review).proposal)
                SpotifyAppendPage.Writing(AppendCommand.Start(reviewed))
            }
        }
    }
    state<SpotifyAppendPage.Writing> {
        onEnter {
            val job = state as SpotifyAppendPage.Writing
            // Once approved, leaving the screen must not cancel a request in flight.
            val result = writes.async { actions.write(job.command) }.await()
            dispatch(AppendFinished(result))
        }
        on<AppendFinished> { target { SpotifyAppendPage.Finished(it.result) } }
    }
    state<SpotifyAppendPage.Finished> {
        on<EditAppend> { target { SpotifyAppendPage.Enter() } }
        on<RefreshAuthorizedAppend> {
            guard { (state as SpotifyAppendPage.Finished).refreshTarget() != null }
            target {
                val expected = requireNotNull((state as SpotifyAppendPage.Finished).refreshTarget())
                SpotifyAppendPage.Writing(AppendCommand.Refresh(expected))
            }
        }
    }
}

internal class SpotifyAppendComponent(
    context: ComponentContext,
    actions: SpotifyAppendActions,
    writes: CoroutineScope,
    draftShelf: SpotifyAwardDraftShelf? = null,
) {
    val draft: StateFlow<SpotifyAwardDraft?> = draftShelf?.state ?: MutableStateFlow(null)

    private val store =
        context.retainedMachine(
            key = "desktop-spotify-append",
            machine = spotifyAppendMachine(actions, writes),
            initial = SpotifyAppendPage.Enter(),
        )

    val state = store.state

    fun dispatch(action: Action) {
        store.dispatch(action)
    }
}

internal val SpotifyAppendPage.Review.proposal: AppendPreview.Proposed?
    get() = (result as? SpotifyAppendPreviewResult.Show)?.preview as? AppendPreview.Proposed

private suspend fun SpotifyAppendActions.write(command: AppendCommand): SpotifyAppendResult =
    when (command) {
        is AppendCommand.Start -> approve(command.proposal)
        is AppendCommand.Resume -> resume(command.playlist)
        is AppendCommand.Refresh -> refreshAndResume(command.target)
    }

internal fun SpotifyAppendPage.Finished.refreshTarget(): PlaylistTarget? {
    val current = result as? SpotifyAppendResult.Show
    val pause = (current?.status as? SpotifyExportStatus.Paused)?.reason
    return current?.target?.takeIf { pause == AppendPause.Blocked(BlockedReason.RefreshRequired) }
}
