package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCodes
import music.discovery.provider.RecordingMbid
import music.discovery.provider.spotify.AccountAvailability
import music.discovery.provider.spotify.ExactIsrc
import music.discovery.provider.spotify.SpotifyCatalogCandidate
import music.discovery.provider.spotify.SpotifyCatalogLookup
import music.discovery.provider.spotify.SpotifyCatalogSelection
import music.discovery.provider.spotify.SpotifyTrackUri
import kotlin.test.Test
import kotlin.test.assertEquals

class SpotifyCatalogScreenTest {
    @Test
    fun lookupDoesNotPickAVersionAndVerifiesOnlyTheExplicitCandidate() =
        runTest {
            val actions = CatalogFixture()
            val store =
                MachineStore(
                    spotifyCatalogMachine(actions) { error("No MusicBrainz request authorized") },
                    SpotifyCatalogPage.Entry(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                val code = requireNotNull(ExactIsrc.parse("USXYZ2600001"))
                store.dispatchAndAwait(SearchSpotify(null))
                assertEquals(0, actions.searches)
                store.dispatchAndAwait(SearchSpotify(code))
                store.state.first { it.context is SpotifyCatalogPage.Review }
                assertEquals(1, actions.searches)
                assertEquals(emptyList(), actions.picks)
                store.dispatchAndAwait(PickSpotifyCandidate(actions.unknown.uri))
                assertEquals(emptyList(), actions.picks)
                store.dispatchAndAwait(PickSpotifyCandidate(actions.verified.uri))
                store.state.first { it.context is SpotifyCatalogPage.Result }
                assertEquals(listOf(actions.verified.uri), actions.picks)
            } finally {
                store.close()
            }
        }

    @Test
    fun readingMusicBrainzDoesNotSendAnythingToSpotifyBeforeChoosingAReturnedCode() =
        runTest {
            val actions = CatalogFixture()
            val reviewed = RecordingMbid("11111111-0000-0000-0000-000000000000")
            val first = requireNotNull(ExactIsrc.parse("USXYZ2600001"))
            val second = requireNotNull(ExactIsrc.parse("USXYZ2600002"))
            val store =
                MachineStore(
                    spotifyCatalogMachine(actions) { requested ->
                        assertEquals(reviewed, requested)
                        PublicRead.Available(RecordingCodes(reviewed, listOf(first)))
                    },
                    SpotifyCatalogPage.Entry(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(LookupRecordingCodes(reviewed))
                store.state.first { it.context is SpotifyCatalogPage.CodeReview }
                assertEquals(0, actions.searches)
                store.dispatchAndAwait(SearchWithCode(second))
                assertEquals(0, actions.searches)
                store.dispatchAndAwait(SearchWithCode(first))
                store.state.first { it.context is SpotifyCatalogPage.Review }
                assertEquals(1, actions.searches)
            } finally {
                store.close()
            }
        }
}

private class CatalogFixture : SpotifyCatalogActions {
    val verified = candidate("0000000000000000000001", AccountAvailability.Available)
    val unknown = candidate("0000000000000000000002", AccountAvailability.Unknown)
    val picks = mutableListOf<SpotifyTrackUri>()
    var searches = 0
        private set

    override suspend fun lookup(
        isrc: ExactIsrc,
        offset: Int,
    ): SpotifyCatalogLookup {
        searches++
        return SpotifyCatalogLookup.Review(listOf(verified, unknown), hasMore = false)
    }

    override suspend fun confirm(
        isrc: ExactIsrc,
        selected: SpotifyTrackUri,
    ): SpotifyCatalogSelection {
        picks += selected
        return SpotifyCatalogSelection.Confirmed(verified)
    }

    private fun candidate(
        id: String,
        status: AccountAvailability,
    ): SpotifyCatalogCandidate =
        SpotifyCatalogCandidate(
            SpotifyTrackUri("spotify:track:$id"),
            "Song",
            listOf("Band"),
            "Album",
            status,
        )
}
