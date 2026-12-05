package music.discovery

import actron.core.Action
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.MachineStore
import actron.statechart.machine.screenMachine
import actron.test.dispatchAndAwait
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ActronCompatibilityTest {
    @Test
    fun aPublishedActronScreenMachineProcessesATypedTransition() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val definition =
                screenMachine<ProbeState, ProbeAction, Nothing>(
                    id = DefinitionId("music-discovery-dependency-probe"),
                    version = DefinitionVersion("1"),
                    initial = ProbeState.Idle,
                ) {
                    state<ProbeState.Idle> {
                        on<ProbeAction.Start> { target { ProbeState.Ready } }
                    }
                    state<ProbeState.Ready>()
                }
            val store = MachineStore(definition, ProbeState.Idle, this, coroutineContext = dispatcher)
            try {
                store.dispatchAndAwait(ProbeAction.Start)
                assertEquals(ProbeState.Ready, store.currentState.context)
            } finally {
                store.close()
            }
        }

    private sealed interface ProbeState {
        data object Idle : ProbeState

        data object Ready : ProbeState
    }

    private sealed interface ProbeAction : Action {
        data object Start : ProbeAction
    }
}
