package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import music.discovery.credential.CredentialMaterial
import music.discovery.provider.RetryHint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val PLAYLIST_ID = "0000000000000000000001"
private const val ACCOUNT_ID = "fixture-account"
private const val MOCK_BEARER = "synthetic.token"
private val destination = PlaylistTarget(ACCOUNT_ID, PLAYLIST_ID)
private val fixtureTracks =
    (1..107).map { index ->
        val id = index.toString().padStart(22, '0')
        SpotifyTrackUri("spotify:track:$id")
    }

class SpotifyHttpTransportTest {
    @Test
    fun paginatesOnlyTheFixedHostAndVerifiesTheSnapshotTwice() =
        runTest {
            val offsets = mutableListOf<Int>()
            var snapshots = 0
            val engine =
                MockEngine { call ->
                    assertEquals("api.spotify.com", call.url.host)
                    assertEquals("Bearer $MOCK_BEARER", call.headers[HttpHeaders.Authorization])
                    assertEquals(HttpMethod.Get, call.method)
                    when (call.url.encodedPath) {
                        "/v1/me" -> {
                            respond("""{"id":"old-display-id","account_id":"$ACCOUNT_ID"}""")
                        }

                        "/v1/playlists/$PLAYLIST_ID" -> {
                            snapshots++
                            assertEquals("id,snapshot_id", call.url.parameters["fields"])
                            respond(snapshot())
                        }

                        "/v1/playlists/$PLAYLIST_ID/items" -> {
                            assertEquals("50", call.url.parameters["limit"])
                            val offset = requireNotNull(call.url.parameters["offset"]).toInt()
                            offsets += offset
                            respond(page(offset))
                        }

                        else -> {
                            error("Unexpected fixed-host route")
                        }
                    }
                }
            withTransport(engine) { transport ->
                val read = assertIs<PlaylistRead.Complete>(transport.read(destination))
                assertEquals(fixtureTracks, read.items)
                assertEquals(listOf(0, 50, 100), offsets)
                assertEquals(SnapshotVersion("stable"), read.version)
                assertEquals(2, snapshots)
            }
        }

    @Test
    fun anotherAccountDoesNotReadThePlaylist() =
        runTest {
            var requests = 0
            val engine =
                MockEngine {
                    requests++
                    respond("""{"id":"$ACCOUNT_ID","account_id":"some-other-account"}""")
                }
            withTransport(engine) {
                assertEquals(PlaylistRead.WrongAccount, it.read(destination))
            }
            assertEquals(1, requests)
        }

    @Test
    fun bodyAndWriteReceiptUseTheDocumentedEndpoint() =
        runTest {
            val tracks = fixtureTracks.take(100)
            val engine =
                MockEngine { call ->
                    assertEquals(HttpMethod.Post, call.method)
                    assertEquals("/v1/playlists/$PLAYLIST_ID/items", call.url.encodedPath)
                    val content = assertIs<OutgoingContent.ByteArrayContent>(call.body)
                    val body = content.bytes().decodeToString()
                    assertEquals(SpotifyAppendBody(tracks.map { it.value }), body.decodeSpotify())
                    respond("""{"snapshot_id":"updated"}""", HttpStatusCode.Created)
                }
            withTransport(engine) {
                assertEquals(WriteReceipt.Acknowledged, it.post(destination, tracks))
            }
        }

    @Test
    fun distinguishesQuotaAuthAndTransportAmbiguityWithoutRepeatingThePost() =
        runTest {
            var attempt = 0
            val engine =
                MockEngine {
                    when (++attempt) {
                        1 -> {
                            respond("", HttpStatusCode.Unauthorized)
                        }

                        2 -> {
                            respond("", HttpStatusCode.Forbidden)
                        }

                        3 -> {
                            respond(
                                """{"error":{"reason":"QUOTA_EXCEEDED"}}""",
                                HttpStatusCode.TooManyRequests,
                                headersOf(HttpHeaders.RetryAfter, "9"),
                            )
                        }

                        4 -> {
                            respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "9"))
                        }

                        else -> {
                            throw IOException("Synthetic dropped response")
                        }
                    }
                }
            withTransport(engine) { transport ->
                val items = fixtureTracks.take(1)
                assertRejected(transport, items, SpotifyProblem.AuthenticationRequired)
                assertRejected(transport, items, SpotifyProblem.Forbidden)
                assertRejected(transport, items, SpotifyProblem.QuotaExceeded)
                assertRejected(transport, items, SpotifyProblem.Throttled(RetryHint.Seconds(9)))
                assertEquals(WriteReceipt.Uncertain, transport.post(destination, items))
                assertEquals(5, attempt)
            }
        }
}

private suspend fun assertRejected(
    transport: SpotifyHttpTransport,
    items: List<SpotifyTrackUri>,
    problem: SpotifyProblem,
) {
    assertEquals(WriteReceipt.Rejected(problem), transport.post(destination, items))
}

private suspend fun withTransport(
    engine: MockEngine,
    work: suspend (SpotifyHttpTransport) -> Unit,
) {
    engine.use {
        CredentialMaterial(MOCK_BEARER.encodeToByteArray()).use { token ->
            SpotifyHttpTransport(engine, token).use { transport -> work(transport) }
        }
    }
}

private fun snapshot(): String = """{"id":"$PLAYLIST_ID","snapshot_id":"stable"}"""

private fun page(offset: Int): String {
    val items = fixtureTracks.drop(offset).take(50)
    val next = if (offset + items.size < fixtureTracks.size) "\"https://another.example/never-use\"" else "null"
    val body = items.joinToString { """{"is_local":false,"item":{"type":"track","uri":"${it.value}"}}""" }
    return """{"offset":$offset,"total":${fixtureTracks.size},"next":$next,"items":[$body]}"""
}
