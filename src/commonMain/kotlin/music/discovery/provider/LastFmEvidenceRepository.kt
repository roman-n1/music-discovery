package music.discovery.provider

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import music.discovery.Recording
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val MAX_IN_MEMORY_OBSERVATIONS = 256
private val MIN_REQUEST_SPACING = 1.seconds
private val OBSERVATION_FRESHNESS = 5.minutes
private val DEFAULT_RETRY_WAIT = 1.minutes

/** Owned by one client/credential session. Does not persist provider data or retry silently. */
internal class LastFmEvidenceRepository(
    private val client: LastFmClient,
    private val now: () -> Duration = monotonicElapsed(),
) {
    private val lane = Mutex()
    private val tracks = LinkedHashMap<Recording, CachedTrack>()
    private var nextStart = Duration.ZERO
    private var cooldownUntil = Duration.ZERO

    suspend fun observation(recording: Recording): LastFmRead =
        lane.withLock {
            val cached = tracks.remove(recording)
            if (cached != null && now() - cached.received < OBSERVATION_FRESHNESS) {
                tracks[recording] = cached
                return@withLock cached.result
            }
            val result = read<LastFmRead>(::rateLimited) { client.observation(recording) }
            if (result is LastFmRead.Observed) {
                tracks[recording] = CachedTrack(now(), result)
                if (tracks.size > MAX_IN_MEMORY_OBSERVATIONS) tracks.remove(tracks.keys.first())
            }
            result
        }

    suspend fun album(request: LastFmAlbumRequest): LastFmAlbumRead =
        lane.withLock {
            read(::rateLimited) { client.album(request) }
        }

    private suspend fun <T> read(
        limited: (RetryHint) -> T,
        request: suspend () -> T,
    ): T {
        val current = now()
        if (current < cooldownUntil) return limited((cooldownUntil - current).remainingHint())

        val wait = nextStart - current
        if (wait.isPositive()) delay(wait)
        nextStart = now() + MIN_REQUEST_SPACING
        val result = request()
        if (result is LastFmRead.RateLimited) cooldownUntil = now() + result.retryAfter.duration()
        return result
    }
}

private data class CachedTrack(
    val received: Duration,
    val result: LastFmRead.Observed,
)

private fun monotonicElapsed(): () -> Duration {
    val start = TimeSource.Monotonic.markNow()
    return start::elapsedNow
}

private fun rateLimited(hint: RetryHint): LastFmRead.RateLimited = LastFmRead.RateLimited(hint)

private fun RetryHint.duration(): Duration =
    when (this) {
        is RetryHint.Seconds -> value.seconds
        RetryHint.Unspecified -> DEFAULT_RETRY_WAIT
    }

private fun Duration.remainingHint(): RetryHint {
    if (isInfinite()) return RetryHint.Unspecified
    val whole = inWholeSeconds
    return RetryHint.Seconds(if (this > whole.seconds) whole + 1 else whole)
}
