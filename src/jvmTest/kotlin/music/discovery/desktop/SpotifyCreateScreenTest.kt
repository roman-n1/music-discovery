package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.provider.spotify.CreatePlaylistKey
import music.discovery.provider.spotify.CreatePlaylistOutcome
import music.discovery.provider.spotify.CreatePlaylistResult
import music.discovery.provider.spotify.NewPlaylistName
import kotlin.test.Test
import kotlin.test.assertEquals

class SpotifyCreateScreenTest {
    @Test
    fun reviewAndRecheckNeverCreateUntilTheAccountAndNameAreApproved() =
        runTest {
            val actions = CreateScreenFixture()
            val store =
                MachineStore(
                    spotifyCreateMachine(actions, backgroundScope),
                    SpotifyCreatePage.Entry(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                val name = requireNotNull(NewPlaylistName.parse("Example New Playlist"))
                store.dispatchAndAwait(ApproveCreation)
                assertEquals(emptyList(), actions.sent)
                store.dispatchAndAwait(CheckCreation(name))
                store.state.first { it.context is SpotifyCreatePage.Result }
                assertEquals(emptyList(), actions.sent)
                store.dispatchAndAwait(EditCreation)
                store.dispatchAndAwait(ReviewCreation(name))
                store.state.first { it.context is SpotifyCreatePage.Review }
                assertEquals(emptyList(), actions.sent)
                store.dispatchAndAwait(ApproveCreation)
                store.state.first { it.context is SpotifyCreatePage.Result }
                assertEquals(listOf(CreatePlaylistKey("fixture-account", name)), actions.sent)
            } finally {
                store.close()
            }
        }
}

private class CreateScreenFixture : SpotifyCreateActions {
    val sent = mutableListOf<CreatePlaylistKey>()

    override suspend fun prepare(name: NewPlaylistName): SpotifyCreateReview =
        SpotifyCreateReview.Ready(CreatePlaylistKey("fixture-account", name))

    override suspend fun approve(expected: CreatePlaylistKey): SpotifyCreateResult {
        sent += expected
        val pending = CreatePlaylistResult.Recorded(CreatePlaylistOutcome.InDoubt)
        return SpotifyCreateResult.Outcome(pending)
    }

    private val notFound = SpotifyCreateResult.Outcome(CreatePlaylistResult.NoRecord)

    override suspend fun inspect(name: NewPlaylistName): SpotifyCreateResult = notFound
}
