package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import music.discovery.Recording
import music.discovery.RecordingId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LastFmTest {
    private val recording = Recording(RecordingId("fixture", "id"), "Song (Live)", "Björk", "Live")
    private val date = "2026-12-05T00:00:00Z"

    @Test
    fun globalZeroIsObservedAndUserCountIsIgnored() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals("ws.audioscrobbler.com", request.url.host)
                    assertEquals("track.getInfo", request.url.parameters["method"])
                    assertEquals("Song (Live)", request.url.parameters["track"])
                    assertEquals("Björk", request.url.parameters["artist"])
                    assertEquals("0", request.url.parameters["autocorrect"])
                    assertEquals("mock-key", request.url.parameters["api_key"])
                    assertEquals(null, request.url.parameters["username"])
                    respond(
                        """{"track":{"name":"Song (Live)","artist":{"name":"Björk"},
                            "playcount":"0","userplaycount":"111"}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json; charset=UTF-8"),
                    )
                }
            LastFmClient(engine, "mock-key") { date }.use { client ->
                val reply = client.observation(recording)
                val observed = assertIs<LastFmRead.Observed>(reply)
                assertEquals(0L, observed.observation.value)
                assertEquals(recording.id, observed.observation.recording)
                assertEquals(date, observed.observation.observedAt)
            }
        }

    @Test
    fun neverAcceptsAnotherVersionOrInventsMissingCount() =
        runTest {
            val wrong = """{"track":{"name":"Song","artist":{"name":"Björk"},"playcount":"999"}}"""
            val missing = """{"track":{"name":"Song (Live)","artist":{"name":"Björk"},"userplaycount":"16"}}"""
            val answers = ArrayDeque(listOf(wrong, missing))
            LastFmClient(MockEngine { respond(answers.removeFirst()) }, "mock-key") { date }.use { adapter ->
                assertEquals(LastFmRead.IdentityMismatch, adapter.observation(recording))
                assertEquals(LastFmRead.MissingPlaycount, adapter.observation(recording))
            }
        }

    @Test
    fun doesNotForwardTheKeyToRedirectTargets() =
        runTest {
            var hits = 0
            val engine =
                MockEngine {
                    hits++
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.invalid/"))
                }
            LastFmClient(engine, "mock-key") { date }.use { adapter ->
                assertEquals(LastFmRead.Unavailable, adapter.observation(recording))
            }
            assertEquals(1, hits)
        }

    @Test
    fun handlesHttpAndProviderRateLimitsAndRejectsBadCredentials() =
        runTest {
            val state = ArrayDeque(listOf(1, 2, 3))
            val engine =
                MockEngine {
                    when (state.removeFirst()) {
                        1 -> respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "19"))
                        2 -> respond("""{"error":29,"message":"Too many requests"}""")
                        else -> respond("""{"error":10,"message":"Do not echo upstream body"}""")
                    }
                }
            LastFmClient(engine, "mock-key") { date }.use { adapter ->
                assertEquals(LastFmRead.RateLimited(RetryHint.Seconds(19)), adapter.observation(recording))
                assertEquals(LastFmRead.RateLimited(RetryHint.Unspecified), adapter.observation(recording))
                assertEquals(LastFmRead.AuthenticationRequired, adapter.observation(recording))
            }
        }
}
