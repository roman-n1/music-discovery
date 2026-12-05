package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DESTINATION = "2222222222222222222222"
private const val STABLE_ACCOUNT = "fixture-account"

class SpotifyVisibilityTest {
    @Test
    fun publicUnknownAndChangedPrivacyAreNotAcceptedForApproval() =
        runTest {
            for ((before, after, pages) in listOf(
                Triple("true", "true", 0),
                Triple("null", "null", 0),
                Triple("false", "true", 1),
            )) {
                val fixture = VisibilityFixture(before, after)
                fixture.engine.use { engine ->
                    CredentialMaterial("synthetic-token".encodeToByteArray()).use { token ->
                        SpotifyHttpTransport(engine, token, privateOnly = true).use { transport ->
                            val read = transport.read(PlaylistTarget(STABLE_ACCOUNT, DESTINATION))
                            assertEquals(PlaylistRead.Blocked(SpotifyProblem.Forbidden), read)
                            assertEquals(pages, fixture.pageReads)
                        }
                    }
                }
            }
        }
}

private class VisibilityFixture(
    before: String,
    after: String,
) {
    var pageReads = 0
        private set

    private val visibility = listOf(before, after).iterator()

    val engine =
        MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            when (request.url.encodedPath) {
                "/v1/me" -> {
                    respond("""{"account_id":"$STABLE_ACCOUNT"}""")
                }

                "/v1/playlists/$DESTINATION" -> {
                    assertEquals("id,snapshot_id,public", request.url.parameters["fields"])
                    respond("""{"id":"$DESTINATION","snapshot_id":"v1","public":${visibility.next()}}""")
                }

                "/v1/playlists/$DESTINATION/items" -> {
                    pageReads++
                    respond("""{"offset":0,"total":0,"next":null,"items":[]}""")
                }

                else -> {
                    error("Unexpected mock route")
                }
            }
        }
}
