package music.discovery.desktop

import actron.compose.collectAsUiState
import actron.core.Action
import actron.decompose.retainedMachine
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.screenMachine
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.arkivanov.decompose.ComponentContext
import java.util.UUID

internal sealed interface SpotifyPhase {
    data class Running(
        val operation: SpotifyLinkOperation,
        val previous: SpotifyLinkStatus = SpotifyLinkStatus.Missing,
        val id: UUID = UUID.randomUUID(),
    ) : SpotifyPhase

    data class Ready(
        val status: SpotifyLinkStatus,
    ) : SpotifyPhase
}

internal data class SpotifySettled(
    val id: UUID,
    val status: SpotifyLinkStatus,
) : Action

internal data object SpotifyCancel : Action

internal fun spotifyLinkMachine(actions: SpotifyActions) =
    screenMachine<SpotifyPhase, Action, Nothing>(
        id = DefinitionId("desktop-spotify-connection"),
        version = DefinitionVersion("1"),
        initial = SpotifyPhase.Running(SpotifyLinkOperation.Inspect),
    ) {
        state<SpotifyPhase.Running> {
            onEnter {
                val job = state as SpotifyPhase.Running
                dispatch(SpotifySettled(job.id, actions.perform(job.operation)))
            }
            on<SpotifySettled> {
                guard { result -> result.id == (state as SpotifyPhase.Running).id }
                target { result ->
                    val previous = (state as SpotifyPhase.Running).previous
                    SpotifyPhase.Ready(if (result.status == SpotifyLinkStatus.Unchanged) previous else result.status)
                }
            }
            on<SpotifyCancel> {
                guard { (state as SpotifyPhase.Running).operation.canCancel() }
                target { SpotifyPhase.Ready((state as SpotifyPhase.Running).previous) }
            }
        }
        state<SpotifyPhase.Ready> {
            on<SpotifyLinkOperation> {
                target { operation -> SpotifyPhase.Running(operation, (state as SpotifyPhase.Ready).status) }
            }
        }
    }

internal class SpotifyLinkComponent(
    context: ComponentContext,
    private val actions: SpotifyActions,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-spotify-connection",
            machine = spotifyLinkMachine(actions),
            initial = SpotifyPhase.Running(SpotifyLinkOperation.Inspect),
        )

    val state = store.state

    fun controls(phase: SpotifyPhase): SpotifyLinkView = phase.view(actions.storage)

    fun dispatch(action: Action) {
        store.dispatch(action)
    }
}

@Composable
internal fun spotifyLink(component: SpotifyLinkComponent) {
    val snapshot by component.state.collectAsUiState()
    val view = component.controls(snapshot.context)
    Text(desktopText("spotifyIntro"))
    Text(view.text)
    view.controls.forEach { control ->
        Button(onClick = { component.dispatch(control.action) }) { Text(control.label) }
    }
}
