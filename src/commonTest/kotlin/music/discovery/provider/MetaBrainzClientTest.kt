package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MetaBrainzClientTest {
    private val first = RecordingMbid("11111111-1111-4111-8111-111111111111")
    private val second = RecordingMbid("22222222-2222-4222-8222-222222222222")
    private val agent = "MusicDiscovery-test/1 (https://example.invalid)"

    @Test
    fun searchEscapesPhrasesAndReturnsBothVersionsForReview() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals("musicbrainz.org", request.url.host)
                    assertEquals("/ws/2/recording", request.url.encodedPath)
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals(agent, request.headers[HttpHeaders.UserAgent])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertEquals(
                        """recording:"Song \"Live\"" AND artist:"Björk" AND release:"Set" """.trim(),
                        request.url.parameters["query"],
                    )
                    respond(
                        """
                        {"recordings":[
                          {"id":"${first.value}","title":"Song","disambiguation":"live",
                           "artist-credit":[{"name":"Björk"}],"releases":[{"title":"Set"}]},
                          {"id":"${second.value}","title":"Song","disambiguation":"studio",
                           "artist-credit":[{"name":"Björk"}],"releases":[{"title":"Set"}]}
                        ]}
                        """.trimIndent(),
                    )
                }
            engine.use {
                MetaBrainzClient(engine, agent).use { client ->
                    val result = client.candidates(CatalogQuery("Song \"Live\"", "Björk", "Set"))
                    val found = assertIs<PublicRead.Available<List<RecordingCandidate>>>(result).value
                    assertEquals(listOf(first, second), found.map { it.id })
                    assertEquals(listOf("live", "studio"), found.map { it.disambiguation })
                }
            }
        }

    @Test
    fun onlyConfirmedIdsAreSentAndZeroIsNotMissing() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals("api.listenbrainz.org", request.url.host)
                    assertEquals("/1/popularity/recording", request.url.encodedPath)
                    assertEquals(HttpMethod.Post, request.method)
                    assertNull(request.headers[HttpHeaders.Authorization])
                    val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
                    assertEquals("""{"recording_mbids":["${first.value}","${second.value}"]}""", body)
                    respond(
                        """
                        [
                          {"recording_mbid":"${first.value}","total_listen_count":0,"total_user_count":0},
                          {"recording_mbid":"${second.value}","total_listen_count":null,"total_user_count":null}
                        ]
                        """.trimIndent(),
                    )
                }
            engine.use {
                MetaBrainzClient(engine, agent).use { client ->
                    val result = client.listenCounts(listOf(first, second, first))
                    val expected = mapOf(first to ListenCounts.Observed(0, 0), second to ListenCounts.Missing)
                    assertEquals(PublicRead.Available(expected), result)
                }
            }
        }

    @Test
    fun throttlingAndUnexpectedIdsAreNotSuccessfulLookups() =
        runTest {
            val engine =
                MockEngine { request ->
                    when (request.method) {
                        HttpMethod.Get -> {
                            respond("", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.RetryAfter, "23"))
                        }

                        else -> {
                            respond(
                                """
                                [{"recording_mbid":"${second.value}","total_listen_count":0,"total_user_count":0}]
                                """.trimIndent(),
                            )
                        }
                    }
                }
            engine.use {
                MetaBrainzClient(engine, agent).use { client ->
                    val lookup = client.candidates(CatalogQuery("A", "B", ""))
                    assertEquals(PublicRead.Throttled(RetryHint.Seconds(23)), lookup)
                    assertEquals(PublicRead.InvalidResponse, client.listenCounts(listOf(first)))
                }
            }
        }
}
