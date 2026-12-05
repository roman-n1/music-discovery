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

internal sealed interface IntegrationPhase {
    data class Working(
        val operation: LastFmOperation,
        val previous: LastFmStatus = LastFmStatus.NotConfigured,
    ) : IntegrationPhase

    data class Ready(
        val status: LastFmStatus,
    ) : IntegrationPhase
}

internal data class IntegrationResult(
    val status: LastFmStatus,
) : Action

internal fun integrationMachine(actions: LastFmActions) =
    screenMachine<IntegrationPhase, Action, Nothing>(
        id = DefinitionId("desktop-lastfm-integration"),
        version = DefinitionVersion("1"),
        initial = IntegrationPhase.Working(LastFmOperation.Inspect),
    ) {
        state<IntegrationPhase.Working> {
            onEnter {
                val operation = (state as IntegrationPhase.Working).operation
                dispatch(IntegrationResult(actions.perform(operation)))
            }
            on<IntegrationResult> {
                target { result ->
                    val previous = (state as IntegrationPhase.Working).previous
                    IntegrationPhase.Ready(if (result.status == LastFmStatus.Unchanged) previous else result.status)
                }
            }
        }
        state<IntegrationPhase.Ready> {
            on<LastFmOperation> {
                target { operation ->
                    IntegrationPhase.Working(operation, (state as IntegrationPhase.Ready).status)
                }
            }
        }
    }

internal class LastFmComponent(
    context: ComponentContext,
    private val actions: LastFmActions,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-lastfm-integration",
            machine = integrationMachine(actions),
            initial = IntegrationPhase.Working(LastFmOperation.Inspect),
        )

    val state = store.state

    fun controls(phase: IntegrationPhase): LastFmControls = phase.controls(actions.storage)

    fun dispatch(operation: LastFmOperation) {
        store.dispatch(operation)
    }
}

@Composable
internal fun lastFmContent(component: LastFmComponent) {
    val current by component.state.collectAsUiState()
    val controls = component.controls(current.context)
    Text(desktopText("integrationStatus"))
    Text(controls.message)
    controls.buttons.forEach { button ->
        Button(onClick = { component.dispatch(button.operation) }) { Text(button.label) }
    }
}
