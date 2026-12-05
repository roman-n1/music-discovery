package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val RELEASE = "11111111-0000-0000-0000-000000000000"
private const val OTHER_RELEASE = "99999999-0000-0000-0000-000000000000"
private const val CATALOG = "https://www.last.fm/music/Test+Artist/Test+Album"
private val album = LastFmAlbumRequest(RELEASE, "Test Album", "Test Artist", expectedTrackCount = 2)

class LastFmAlbumTest {
    @Test
    fun asksForAnExactEditionAndReturnsOrderedTracksWithSource() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals("ws.audioscrobbler.com", request.url.host)
                    assertEquals("album.getInfo", request.url.parameters["method"])
                    assertEquals(RELEASE, request.url.parameters["mbid"])
                    assertNull(request.url.parameters["artist"])
                    assertNull(request.url.parameters["album"])
                    respond(tracklist())
                }
            LastFmClient(engine, "test-key") { "not used" }.use { client ->
                val result = assertIs<LastFmAlbumRead.Available>(client.album(album))
                assertEquals(listOf("Intro", "Song (Live)"), result.tracks.map { it.title })
                assertEquals(listOf(1, 2), result.tracks.map { it.position })
                assertEquals(CATALOG, result.catalogUrl)
            }
        }

    @Test
    fun wrongOrUnverifiedEditionCannotBecomePopularityEvidence() =
        runTest {
            val replies = ArrayDeque(listOf(tracklist(mbid = OTHER_RELEASE), tracklist(mbid = "")))
            LastFmClient(MockEngine { respond(replies.removeFirst()) }, "test-key") { "not used" }.use { client ->
                repeat(2) { assertEquals(LastFmRead.IdentityMismatch, client.album(album)) }
            }
        }

    @Test
    fun incompletePositionsAndMalformedProviderDataAreNotSuccessfulTracklists() =
        runTest {
            val replies = ArrayDeque(listOf(tracklist(secondPosition = 4), tracklist(), """{"album":{"artist":123}}"""))
            LastFmClient(MockEngine { respond(replies.removeFirst()) }, "test-key") { "not used" }.use { client ->
                assertEquals(LastFmAlbumRead.IncompleteTracklist, client.album(album))
                assertEquals(LastFmAlbumRead.IncompleteTracklist, client.album(album.copy(expectedTrackCount = 3)))
                assertEquals(LastFmRead.InvalidResponse, client.album(album))
            }
        }

    @Test
    fun preservesRetryAfterInsteadOfRetryingOrProducingAnEmptyAlbum() =
        runTest {
            val engine =
                MockEngine {
                    respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "21"))
                }
            LastFmClient(engine, "test-key") { "not used" }.use { client ->
                assertEquals(LastFmRead.RateLimited(RetryHint.Seconds(21)), client.album(album))
            }
        }
}

private fun tracklist(
    mbid: String = RELEASE,
    secondPosition: Int = 2,
): String =
    """
    {
      "album": {
        "name": "Test Album",
        "artist": "Test Artist",
        "mbid": "$mbid",
        "url": "$CATALOG",
        "tracks": {
          "track": [
            {"name": "Song (Live)", "artist": {"name": "Test Artist"}, "@attr": {"rank": "$secondPosition"}},
            {"name": "Intro", "artist": {"name": "Test Artist"}, "@attr": {"rank": 1}}
          ]
        }
      }
    }
    """.trimIndent()
