package music.discovery.desktop

import actron.core.Action
import actron.decompose.retainedMachine
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.screenMachine
import com.arkivanov.decompose.ComponentContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import music.discovery.provider.spotify.CreatePlaylistKey
import music.discovery.provider.spotify.NewPlaylistName

internal sealed interface SpotifyCreatePage {
    data class Entry(
        val invalid: Boolean = false,
    ) : SpotifyCreatePage

    data class Preparing(
        val name: NewPlaylistName,
    ) : SpotifyCreatePage

    data class Review(
        val result: SpotifyCreateReview,
    ) : SpotifyCreatePage

    data class Working(
        val command: CreateCommand,
    ) : SpotifyCreatePage

    data class Result(
        val result: SpotifyCreateResult,
    ) : SpotifyCreatePage
}

internal sealed interface CreateCommand {
    data class Submit(
        val expected: CreatePlaylistKey,
    ) : CreateCommand

    data class Inspect(
        val name: NewPlaylistName,
    ) : CreateCommand
}

internal data class ReviewCreation(
    val name: NewPlaylistName?,
) : Action

internal data class CheckCreation(
    val name: NewPlaylistName?,
) : Action

internal data object ApproveCreation : Action

internal data object EditCreation : Action

private data class CreationPrepared(
    val result: SpotifyCreateReview,
) : Action

private data class CreationFinished(
    val result: SpotifyCreateResult,
) : Action

internal fun spotifyCreateMachine(
    actions: SpotifyCreateActions,
    appScope: CoroutineScope,
) = screenMachine<SpotifyCreatePage, Action, Nothing>(
    id = DefinitionId("desktop-spotify-create"),
    version = DefinitionVersion("1"),
    initial = SpotifyCreatePage.Entry(),
) {
    state<SpotifyCreatePage.Entry> {
        on<ReviewCreation> {
            guard { it.name != null }
            target { SpotifyCreatePage.Preparing(requireNotNull(it.name)) }
        }
        on<ReviewCreation> {
            guard { it.name == null }
            target { SpotifyCreatePage.Entry(invalid = true) }
        }
        on<CheckCreation> {
            guard { it.name != null }
            target { SpotifyCreatePage.Working(CreateCommand.Inspect(requireNotNull(it.name))) }
        }
        on<CheckCreation> {
            guard { it.name == null }
            target { SpotifyCreatePage.Entry(invalid = true) }
        }
    }
    state<SpotifyCreatePage.Preparing> {
        onEnter {
            val job = state as SpotifyCreatePage.Preparing
            dispatch(CreationPrepared(actions.prepare(job.name)))
        }
        on<CreationPrepared> { target { SpotifyCreatePage.Review(it.result) } }
    }
    state<SpotifyCreatePage.Review> {
        on<EditCreation> { target { SpotifyCreatePage.Entry() } }
        on<ApproveCreation> {
            guard { (state as SpotifyCreatePage.Review).result is SpotifyCreateReview.Ready }
            target {
                val reviewed = (state as SpotifyCreatePage.Review).result as SpotifyCreateReview.Ready
                SpotifyCreatePage.Working(CreateCommand.Submit(reviewed.key))
            }
        }
    }
    state<SpotifyCreatePage.Working> {
        onEnter {
            val job = state as SpotifyCreatePage.Working
            val result = appScope.async { actions.run(job.command) }.await()
            dispatch(CreationFinished(result))
        }
        on<CreationFinished> { target { SpotifyCreatePage.Result(it.result) } }
    }
    state<SpotifyCreatePage.Result> {
        on<EditCreation> { target { SpotifyCreatePage.Entry() } }
    }
}

internal class SpotifyCreateComponent(
    context: ComponentContext,
    actions: SpotifyCreateActions,
    appScope: CoroutineScope,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-spotify-create",
            machine = spotifyCreateMachine(actions, appScope),
            initial = SpotifyCreatePage.Entry(),
        )

    val state = store.state

    fun dispatch(action: Action) {
        store.dispatch(action)
    }
}

private suspend fun SpotifyCreateActions.run(command: CreateCommand): SpotifyCreateResult =
    when (command) {
        is CreateCommand.Submit -> approve(command.expected)
        is CreateCommand.Inspect -> inspect(command.name)
    }
