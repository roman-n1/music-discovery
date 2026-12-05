package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.parseQueryString
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val CLIENT = "0123456789abcdef0123456789abcdef"
private const val CODE = "auth-code-fixture"
private const val ACCESS = "access-fixture"
private const val REFRESH = "refresh-fixture"

class SpotifyTokenClientTest {
    @Test
    fun oneFixedHostFormExchangeOmitsAClientSecretAndDoesNotExposeTheToken() =
        runTest {
            SpotifyPkce.create(CLIENT, 34567).use { attempt ->
                val verifier = attempt.withVerifier { it.decodeToString() }
                val engine =
                    MockEngine { call ->
                        assertEquals("https://accounts.spotify.com/api/token", call.url.toString())
                        assertEquals(HttpMethod.Post, call.method)
                        assertNull(call.headers[HttpHeaders.Authorization])
                        val content = assertIs<OutgoingContent.ByteArrayContent>(call.body)
                        val fields = parseQueryString(content.bytes().decodeToString())
                        assertEquals("authorization_code", fields["grant_type"])
                        assertEquals(CODE, fields["code"])
                        assertEquals(CLIENT, fields["client_id"])
                        assertEquals(attempt.redirect.toString(), fields["redirect_uri"])
                        assertEquals(verifier, fields["code_verifier"])
                        assertNull(fields["client_secret"])
                        respond(tokens())
                    }
                engine.use {
                    SpotifyTokenClient(engine).use { client ->
                        CredentialMaterial(CODE.encodeToByteArray()).use { code ->
                            val result = assertIs<SpotifyTokenResult.Granted>(client.exchange(attempt, code))
                            result.tokens.use { returned ->
                                assertEquals(ACCESS, returned.access.withBytes { it.decodeToString() })
                                assertEquals(REFRESH, returned.refresh.withBytes { it.decodeToString() })
                                assertFalse(returned.toString().contains(ACCESS))
                            }
                        }
                    }
                }
            }
        }

    @Test
    fun refreshUsesThePublicClientAndRetainsPriorRefreshTokenWhenOmitted() =
        runTest {
            val engine =
                MockEngine { call ->
                    val body = assertIs<OutgoingContent.ByteArrayContent>(call.body)
                    val form = parseQueryString(body.bytes().decodeToString())
                    assertEquals("refresh_token", form["grant_type"])
                    assertEquals(REFRESH, form["refresh_token"])
                    assertEquals(CLIENT, form["client_id"])
                    assertNull(form["client_secret"])
                    assertNull(form["code_verifier"])
                    respond("""{"access_token":"$ACCESS","token_type":"Bearer","expires_in":3600}""")
                }
            engine.use {
                SpotifyTokenClient(engine).use { client ->
                    CredentialMaterial(REFRESH.encodeToByteArray()).use { old ->
                        val result = assertIs<SpotifyTokenResult.Granted>(client.refresh(CLIENT, old))
                        result.tokens.use { returned ->
                            assertEquals(REFRESH, returned.refresh.withBytes { it.decodeToString() })
                        }
                    }
                }
            }
        }

    @Test
    fun missingScopeAndOAuthRejectionAreDifferentAndAreNotRetried() =
        runTest {
            var calls = 0
            val engine =
                MockEngine {
                    if (++calls == 1) {
                        respond(tokens(scope = "playlist-read-private"))
                    } else {
                        respond("""{"error_description":"ignored"}""", HttpStatusCode.BadRequest)
                    }
                }
            engine.use {
                SpotifyTokenClient(engine).use { client ->
                    SpotifyPkce.create(CLIENT, 34567).use { attempt ->
                        CredentialMaterial(CODE.encodeToByteArray()).use { code ->
                            assertEquals(SpotifyTokenResult.InsufficientScope, client.exchange(attempt, code))
                            assertEquals(SpotifyTokenResult.Rejected, client.exchange(attempt, code))
                        }
                    }
                }
            }
            assertEquals(2, calls)
        }
}

private fun tokens(scope: String = "playlist-read-private playlist-modify-private"): String =
    """
    {
      "access_token":"$ACCESS",
      "refresh_token":"$REFRESH",
      "token_type":"Bearer",
      "expires_in":3600,
      "scope":"$scope"
    }
    """.trimIndent()
