package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val ISRC = "USXYZ2600001"
private const val FIRST_TRACK = "0000000000000000000001"
private const val SECOND_TRACK = "0000000000000000000002"
private const val FOREIGN_TRACK = "0000000000000000000003"

class SpotifyExactCatalogTest {
    @Test
    fun searchUsesOnlyTheIsrcAndSurfacesMultipleExactCandidates() =
        runTest {
            val fixture =
                MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("api.spotify.com", request.url.host)
                    assertEquals("/v1/search", request.url.encodedPath)
                    assertEquals("isrc:$ISRC", request.url.parameters["q"])
                    assertEquals("track", request.url.parameters["type"])
                    assertEquals("10", request.url.parameters["limit"])
                    assertEquals(setOf("q", "type", "limit", "offset"), request.url.parameters.names())
                    val items =
                        listOf(
                            trackJson(FIRST_TRACK, ISRC, "true"),
                            trackJson(SECOND_TRACK, ISRC, "null"),
                            trackJson(FOREIGN_TRACK, "USXYZ2600099", "true"),
                        )
                    respond("""{"tracks":{"offset":0,"total":3,"next":null,"items":[${items.joinToString()}]}}""")
                }
            fixture.use { engine ->
                CredentialMaterial("fixture-token".encodeToByteArray()).use { token ->
                    SpotifyExactCatalog(engine, token).use { catalog ->
                        val review = assertIs<SpotifyCatalogLookup.Review>(catalog.lookup(requireIsrc()))
                        val options = review.candidates
                        val expectedUris = listOf("spotify:track:$FIRST_TRACK", "spotify:track:$SECOND_TRACK")
                        val expectedAvailability = listOf(AccountAvailability.Available, AccountAvailability.Unknown)
                        assertEquals(expectedUris, options.map { it.uri.value })
                        assertEquals(expectedAvailability, options.map { it.availability })
                        assertEquals("https://open.spotify.com/track/$FIRST_TRACK", options.first().providerLink)
                        assertEquals(false, review.hasMore)
                    }
                }
            }
        }

    @Test
    fun confirmationDoesNotSilentlyReplaceThePickedTrackOrAssumeMarketAccess() =
        runTest {
            val outcomes =
                listOf(
                    trackJson(SECOND_TRACK, ISRC, "true") to SpotifyCatalogSelection.IdentityChanged,
                    trackJson(FIRST_TRACK, ISRC, "null") to SpotifyCatalogSelection.MarketNotVerified,
                    trackJson(FIRST_TRACK, ISRC, "false") to SpotifyCatalogSelection.MarketNotVerified,
                )
            val selected = SpotifyTrackUri("spotify:track:$FIRST_TRACK")
            for ((response, expected) in outcomes) {
                MockEngine { request ->
                    assertEquals("/v1/tracks/$FIRST_TRACK", request.url.encodedPath)
                    respond(response)
                }.use { engine ->
                    CredentialMaterial("fixture-token".encodeToByteArray()).use { token ->
                        SpotifyExactCatalog(engine, token).use { catalog ->
                            assertEquals(expected, catalog.confirm(requireIsrc(), selected))
                        }
                    }
                }
            }
        }

    @Test
    fun acceptsFormattedRecordingCodesButNotOtherIdentifiers() {
        assertEquals(ISRC, ExactIsrc.parse("us-xyz-26-00001")?.value)
        assertNull(ExactIsrc.parse("spotify:track:$FIRST_TRACK"))
    }
}

private fun requireIsrc(): ExactIsrc = requireNotNull(ExactIsrc.parse(ISRC))

private fun trackJson(
    id: String,
    isrc: String,
    available: String,
): String =
    """
    {"id":"$id","uri":"spotify:track:$id","type":"track","name":"Fixture recording",
     "artists":[{"name":"Fixture artist"}],"album":{"name":"Fixture edition"},
     "external_ids":{"isrc":"$isrc"},"is_playable":$available}
    """.trimIndent()
