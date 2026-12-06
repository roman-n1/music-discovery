package music.discovery.desktop

import actron.core.Action
import actron.decompose.retainedMachine
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.screenMachine
import com.arkivanov.decompose.ComponentContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

internal sealed interface TransferScreen {
    data class Entry(
        val result: TransferResult,
    ) : TransferScreen

    data class Working(
        val task: TransferTask,
    ) : TransferScreen
}

internal sealed interface TransferTask {
    data class ActionTask(
        val action: TransferAction,
    ) : TransferTask

    data class Send(
        val review: TransferResult.Review,
    ) : TransferTask
}

internal data object TransferConfirm : Action

internal data object TransferCancelReview : Action

private data class TransferFinished(
    val result: TransferResult,
) : Action

internal fun transferMachine(
    actions: LastFmTransferActions,
    scope: CoroutineScope,
) = screenMachine<TransferScreen, Action, Nothing>(
    id = DefinitionId("desktop-last-fm-transfer"),
    version = DefinitionVersion("1"),
    initial = newTransferScreen(),
) {
    state<TransferScreen.Entry> {
        on<TransferAction> { target { TransferScreen.Working(TransferTask.ActionTask(it)) } }
        on<TransferCancelReview> { target { newTransferScreen() } }
        on<TransferConfirm> {
            guard { (state as TransferScreen.Entry).result.readyToSend() }
            target {
                val review = (state as TransferScreen.Entry).result as TransferResult.Review
                TransferScreen.Working(TransferTask.Send(review))
            }
        }
    }
    state<TransferScreen.Working> {
        onEnter {
            val result =
                when (val task = (state as TransferScreen.Working).task) {
                    is TransferTask.ActionTask -> actions.perform(task.action)
                    is TransferTask.Send -> scope.async { actions.approve(task.review) }.await()
                }
            dispatch(TransferFinished(result))
        }
        on<TransferFinished> { target { TransferScreen.Entry(it.result) } }
    }
}

internal class LastFmTransferComponent(
    context: ComponentContext,
    actions: LastFmTransferActions,
    scope: CoroutineScope,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-last-fm-transfer",
            machine = transferMachine(actions, scope),
            initial = newTransferScreen(),
        )

    val state = store.state

    fun dispatch(action: Action) = store.dispatch(action)
}

private val startScreen = TransferScreen.Entry(TransferResult.Status("lfTransferNoChange"))

internal fun newTransferScreen(): TransferScreen.Entry = startScreen

internal fun TransferResult.readyToSend(): Boolean = this is TransferResult.Review && value.plan.count > 0
