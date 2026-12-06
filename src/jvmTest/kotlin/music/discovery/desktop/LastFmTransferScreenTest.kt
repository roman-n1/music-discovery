package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.provider.lastfmimport.TransferPlan
import music.discovery.provider.lastfmimport.TransferReview
import music.discovery.provider.lastfmimport.TransferRun
import music.discovery.provider.lastfmimport.TransferTotals
import music.discovery.provider.lastfmimport.TransferTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class LastFmTransferScreenTest {
    @Test
    fun writeOnlyStartsAfterTheUserApprovesTheReviewedAccount() =
        runTest {
            val actions = FakeTransferActions()
            val store =
                MachineStore(
                    transferMachine(actions, backgroundScope),
                    newTransferScreen(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(TransferConfirm)
                assertEquals(emptyList(), actions.writes)
                store.dispatchAndAwait(TransferAction.Preview)
                store.state.first { it.context == TransferScreen.Entry(actions.review) }
                assertEquals(emptyList(), actions.writes)
                store.dispatchAndAwait(TransferConfirm)
                store.state.first { it.context == TransferScreen.Entry(actions.completed) }
                store.dispatchAndAwait(TransferConfirm)
                assertEquals(listOf(actions.review), actions.writes)
            } finally {
                store.close()
            }
        }
}

private class FakeTransferActions : LastFmTransferActions {
    val writes = mutableListOf<TransferResult.Review>()
    private val plan = TransferPlan(listOf(TransferTrack("Example", "Track")), emptyList(), 0)
    val review = TransferResult.Review("example-account", TransferReview(plan, 0))
    val completed = TransferResult.Completed(TransferRun.Complete(TransferTotals(written = 1)))

    override suspend fun perform(action: TransferAction): TransferResult = review

    override suspend fun approve(review: TransferResult.Review): TransferResult {
        writes += review
        return completed
    }
}
