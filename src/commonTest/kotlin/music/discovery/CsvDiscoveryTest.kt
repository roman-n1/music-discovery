package music.discovery

import kotlinx.coroutines.test.runTest
import music.discovery.provider.CatalogQuery
import music.discovery.provider.ListenCounts
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CsvDiscoveryTest {
    @Test
    fun duplicateRowsMayShareLookupButOnlyConfirmedRowsGetEvidence() =
        runTest {
            val id = RecordingMbid("11111111-1111-4111-8111-111111111111")
            val candidate = RecordingCandidate(id, "Song", "Artist", "live", listOf("Set"))
            val discovery = DiscoveryFixture(candidate)
            val playlist = parseLocalCsv("title,artist,album\nSong,Artist,Set\nSong,Artist,Set\n")
            val reviews = lookupCsvRows(playlist.tracks, discovery)
            assertEquals(listOf(2, 3), reviews.map { it.track.row })
            assertEquals(listOf(CatalogQuery("Song", "Artist", "Set")), discovery.queries)
            assertEquals(emptyList(), discovery.requests)
            assertEquals(emptyList(), confirmCsvTracks(reviews, emptyMap()))
            assertFailsWith<IllegalArgumentException> { confirmCsvTracks(reviews, mapOf(999 to id)) }
            val wrongId = RecordingMbid("22222222-2222-4222-8222-222222222222")
            assertFailsWith<IllegalArgumentException> { confirmCsvTracks(reviews, mapOf(3 to wrongId)) }
            val selection = confirmCsvTracks(reviews, mapOf(3 to id))
            val result = enrichCsvTracks(selection, discovery) { "now" }
            val enriched = assertIs<PublicRead.Available<List<DiscoveredTrack>>>(result)
            assertEquals(listOf(listOf(id)), discovery.requests)
            val expected = DiscoveredTrack(selection.single(), ListenCounts.Observed(0, 0), "now")
            assertEquals(listOf(expected), enriched.value)
        }

    @Test
    fun unavailableServiceDoesNotTurnIntoAnExportableSuccess() =
        runTest {
            val id = RecordingMbid("11111111-1111-4111-8111-111111111111")
            val candidate = RecordingCandidate(id, "Song", "Artist", "", emptyList())
            val discovery = DiscoveryFixture(candidate, evidence = PublicRead.Unavailable)
            val confirmed = ConfirmedCsvTrack(LocalTrack(2, "Song", "Artist", ""), candidate)
            assertEquals(PublicRead.Unavailable, enrichCsvTracks(listOf(confirmed), discovery) { "now" })
        }
}

private class DiscoveryFixture(
    private val candidate: RecordingCandidate,
    private val evidence: PublicRead<Map<RecordingMbid, ListenCounts>> =
        PublicRead.Available(mapOf(candidate.id to ListenCounts.Observed(0, 0))),
) : OpenDiscovery {
    val queries = mutableListOf<CatalogQuery>()
    val requests = mutableListOf<List<RecordingMbid>>()

    override suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>> {
        queries += query
        return PublicRead.Available(listOf(candidate))
    }

    override suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>> {
        requests += confirmed
        return evidence
    }

    override fun close() = Unit
}
