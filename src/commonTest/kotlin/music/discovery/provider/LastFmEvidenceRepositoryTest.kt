package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import music.discovery.Recording
import music.discovery.RecordingId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds

private val rec = Recording(RecordingId("fixture", "track-1"), "Song (Live)", "Artist", "Album")

@OptIn(ExperimentalCoroutinesApi::class)
class LastFmEvidenceRepositoryTest {
    @Test
    fun deduplicatesConcurrentReadsAndRefreshesOnlyAfterExpiry() =
        runTest {
            val timestamps = mutableListOf<Long>()
            val engine =
                MockEngine {
                    timestamps += testScheduler.currentTime
                    respond("""{"track":{"name":"Song (Live)","artist":{"name":"Artist"},"playcount":"0"}}""")
                }
            LastFmClient(engine, "test-key") { "2026-12-05T00:00:00Z" }.use { client ->
                val repository = LastFmEvidenceRepository(client) { testScheduler.currentTime.milliseconds }
                List(3) { async { repository.observation(rec) } }.awaitAll().forEach {
                    assertIs<LastFmRead.Observed>(it)
                }
                assertEquals(listOf(0L), timestamps)

                advanceTimeBy(300_000)
                assertIs<LastFmRead.Observed>(repository.observation(rec))
                assertEquals(listOf(0L, 300_000L), timestamps)
            }
        }

    @Test
    fun failedTrackReadIsNotCachedAndRetryAfterBlocksAlbumAndTrackRequests() =
        runTest {
            val starts = mutableListOf<Long>()
            val engine =
                MockEngine {
                    starts += testScheduler.currentTime
                    if (starts.size == 1) {
                        respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2"))
                    } else {
                        respond("""{"track":{"name":"Song (Live)","artist":{"name":"Artist"},"playcount":"0"}}""")
                    }
                }
            LastFmClient(engine, "test-key") { "2026-12-05T00:00:00Z" }.use { client ->
                val repository = LastFmEvidenceRepository(client) { testScheduler.currentTime.milliseconds }
                assertEquals(LastFmRead.RateLimited(RetryHint.Seconds(2)), repository.observation(rec))
                val album = LastFmAlbumRequest("11111111-0000-0000-0000-000000000000", "Album", "Artist", 2)

                advanceTimeBy(1_001)
                assertEquals(LastFmRead.RateLimited(RetryHint.Seconds(1)), repository.album(album))
                assertEquals(listOf(0L), starts)

                advanceTimeBy(999)
                assertIs<LastFmRead.Observed>(repository.observation(rec))
                assertEquals(listOf(0L, 2_000L), starts)
            }
        }
}
