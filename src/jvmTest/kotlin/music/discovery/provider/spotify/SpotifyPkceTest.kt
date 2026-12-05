package music.discovery.provider.spotify

import kotlinx.coroutines.runBlocking
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import java.time.Duration as JavaDuration

private const val CLIENT_ID = "0123456789abcdef0123456789abcdef"
private const val STATE_FIELD = "state"
private const val TEST_CODE = "public-fixture-code"

class SpotifyPkceTest {
    @Test
    fun buildsS256PublicClientRequestWithPrivatePlaylistScopesOnly() {
        val vector = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", spotifyChallenge(vector))
        SpotifyPkce.create(CLIENT_ID, 34567).use { request ->
            val fields = request.authorizationUrl.parameters
            assertEquals("accounts.spotify.com", request.authorizationUrl.host)
            assertEquals("S256", fields["code_challenge_method"])
            assertEquals("playlist-read-private playlist-modify-private", fields["scope"])
            assertEquals(request.redirect.toString(), fields["redirect_uri"])
            assertNull(fields["code_verifier"])
            assertNull(fields["client_secret"])
            assertEquals(
                fields["code_challenge"],
                request.withVerifier { spotifyChallenge(it.decodeToString()) },
            )
            assertFalse(request.toString().contains(CLIENT_ID))
        }
    }

    @Test
    fun verifiesStateRouteAndRejectsDuplicateParameters() {
        SpotifyPkce.create(CLIENT_ID, 34567).use { request ->
            val state = requireNotNull(request.authorizationUrl.parameters[STATE_FIELD])
            val callback = request.redirect
            assertEquals(AuthorizationReturn.Unrecognized, request.accept(URI("$callback?state=wrong&code=$TEST_CODE")))
            val duplicate = URI("$callback?state=$state&state=$state&code=$TEST_CODE")
            assertEquals(AuthorizationReturn.Unrecognized, request.accept(duplicate))
            val badPath = callback.resolve("/another?state=$state&code=$TEST_CODE")
            assertEquals(AuthorizationReturn.Unrecognized, request.accept(badPath))
            assertEquals(AuthorizationReturn.Denied, request.accept(URI("$callback?state=$state&error=access_denied")))
        }
    }

    @Test
    fun listenerAcceptsOneMatchingLoopbackCallbackWithoutEchoingTheCode() =
        runBlocking {
            SpotifyLoopback.open(CLIENT_ID).use { receiver ->
                val request = receiver.pkce
                val state = requireNotNull(request.authorizationUrl.parameters[STATE_FIELD])
                val callback = request.redirect
                val client = HttpClient.newBuilder().proxy(ProxySelector.of(null)).build()
                val invalid = client.get(URI("$callback?state=wrong&code=$TEST_CODE"))
                assertEquals(400, invalid.statusCode())
                val valid = URI("$callback?state=$state&code=$TEST_CODE")
                val accepted = client.get(valid)
                assertEquals(200, accepted.statusCode())
                assertFalse(accepted.body().contains(TEST_CODE))
                assertEquals("no-store", accepted.headers().firstValue("Cache-Control").orElse(""))
                assertEquals(410, client.get(valid).statusCode())
                val grant = assertIs<AuthorizationReturn.Granted>(receiver.await(3.seconds))
                grant.code.use { assertEquals(TEST_CODE, it.withBytes { bytes -> bytes.decodeToString() }) }
                assertEquals(AuthorizationReturn.Closed, receiver.await(3.seconds))
            }
        }
}

private fun HttpClient.get(uri: URI): HttpResponse<String> {
    val request =
        HttpRequest
            .newBuilder(uri)
            .timeout(JavaDuration.ofSeconds(3))
            .GET()
            .build()
    return send(request, HttpResponse.BodyHandlers.ofString())
}
