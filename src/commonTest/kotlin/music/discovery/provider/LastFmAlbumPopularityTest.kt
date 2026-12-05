package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import music.discovery.AlbumCredit
import music.discovery.AlbumObservations
import music.discovery.AlbumUnavailable
import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Classification
import music.discovery.Edition
import music.discovery.Entry
import music.discovery.Generator
import music.discovery.Grouping
import music.discovery.Metric
import music.discovery.Nomination
import music.discovery.ObservationSource
import music.discovery.Parent
import music.discovery.Recipe
import music.discovery.Recording
import music.discovery.RecordingId
import music.discovery.ReleaseId
import music.discovery.Snapshot
import music.discovery.WeightedMetric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

private val cohort =
    (1..5).map {
        val identity = RecordingId("musicbrainz", mbid(it))
        Recording(identity, "Track $it", "Fixture Artist", "Fixture Album")
    }
private val release = ReleaseId("musicbrainz", mbid(90))
private val album = Entry.Album(release, cohort, AlbumCredit.Declared("Fixture Album", "Fixture Artist"))
private const val CATALOG = "https://www.last.fm/music/Fixture+Artist/Fixture+Album"

@OptIn(ExperimentalCoroutinesApi::class)
class LastFmAlbumPopularityTest {
    @Test
    fun ranksOnlyVerifiedExactTracksAndPreservesSeparatelyNominatedRecording() =
        runTest {
            val counts = listOf(10, 50, 30, 20, 40)
            val engine =
                MockEngine { call ->
                    val query = call.url.parameters
                    when (query["method"]) {
                        "album.getInfo" -> {
                            assertEquals(release.value, query["mbid"])
                            respond(albumReply())
                        }

                        "track.getInfo" -> {
                            assertNull(query["track"])
                            assertNull(query["artist"])
                            val index = cohort.indexOfFirst { it.id.value == query["mbid"] }
                            val track = cohort[index]
                            respond(trackReply(track, counts[index]))
                        }

                        else -> {
                            error("Unexpected mock provider operation")
                        }
                    }
                }
            engine.use {
                LastFmClient(engine, "fake-last-fm-key") { "2026-12-05T12:00:00Z" }.use { client ->
                    val repository = LastFmEvidenceRepository(client) { testScheduler.currentTime.milliseconds }
                    val provider = LastFmAlbumPopularity(repository)
                    val snapshot = fixtureSnapshot()
                    val plan = Generator.withAlbumEvidence({ snapshot }, provider).generate(recipe(snapshot))
                    val tracks = plan.playlists.single().tracks
                    assertEquals(listOf("Track 2", "Track 5", "Track 3", "Track 1"), tracks.map { it.recording.title })
                    val sources = tracks.take(3).flatMap { it.evidence.flatMap { item -> item.observations } }
                    assertEquals(List(3) { ObservationSource.ProviderLink(CATALOG) }, sources.map { it.source })
                    assertEquals(0, plan.unresolvedCount)
                }
            }
        }

    @Test
    fun aMatchingTitleDoesNotSubstituteForAWrongRecordingMbid() =
        runTest {
            val expected = cohort.first()
            val other = expected.copy(id = cohort.last().id)
            val engine = MockEngine { respond(trackReply(other, 999)) }
            engine.use {
                LastFmClient(engine, "fake-last-fm-key") { "2026-12-05T12:00:00Z" }.use { client ->
                    assertEquals(LastFmRead.IdentityMismatch, client.observation(expected))
                }
            }
        }

    @Test
    fun differentAlbumOrderStopsBeforeFetchingAnyTrackCounts() =
        runTest {
            val audioCalls = mutableListOf<String>()
            val engine =
                MockEngine { call ->
                    audioCalls += requireNotNull(call.url.parameters["method"])
                    respond(albumReply(cohort.reversed()))
                }
            engine.use {
                LastFmClient(engine, "fake-last-fm-key") { "2026-12-05T12:00:00Z" }.use { client ->
                    val repository = LastFmEvidenceRepository(client) { testScheduler.currentTime.milliseconds }
                    val provider = LastFmAlbumPopularity(repository)
                    val mismatch = AlbumObservations.Unavailable(AlbumUnavailable.DIFFERENT_TRACKLIST)
                    assertEquals(mismatch, provider.observe(album))
                    assertEquals(listOf("album.getInfo"), audioCalls)
                }
            }
        }
}

private fun mbid(index: Int): String = "11111111-0000-0000-0000-${index.toString().padStart(12, '0')}"

private fun albumReply(tracks: List<Recording> = cohort): String {
    val payload =
        tracks
            .mapIndexed { index, track ->
                """{"name":"${track.title}","artist":{"name":"${track.artist}"},"@attr":{"rank":${index + 1}}}"""
            }.joinToString()
    return """
        {"album":{"mbid":"${release.value}","name":"Fixture Album","artist":"Fixture Artist","url":"$CATALOG",
        "tracks":{"track":[$payload]}}}
        """.trimIndent()
}

private fun trackReply(
    track: Recording,
    count: Int,
): String {
    val id = track.id.value
    return """
        {"track":{"name":"${track.title}","mbid":"$id","artist":{"name":"${track.artist}"},"playcount":$count}}
        """.trimIndent()
}

private fun fixtureSnapshot(): Snapshot {
    val category = CategoryId("fixture-category")
    val edition = Edition("fixture", "explicit-award-archive", "2026-12-05")
    val source = "https://example.invalid/fixture"
    val genre = Classification.Genre("Fixture genre")
    val entries =
        listOf(
            Nomination("album", category, source, genre, album),
            Nomination("single", category, source, genre, Entry.Track(cohort.first())),
        )
    return Snapshot(edition, listOf(Category(category, Parent.Root, "Fixture category")), entries)
}

private fun recipe(snapshot: Snapshot): Recipe =
    Recipe(
        edition = snapshot.edition,
        titlePrefix = "Fixture",
        selected = snapshot.categories.map { it.id }.toSet(),
        grouping = Grouping.SINGLE,
        metrics = listOf(WeightedMetric(Metric("last.fm", "global-playcount"))),
    )
