package music.discovery.provider

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.errors.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import music.discovery.Metric
import music.discovery.Observation
import music.discovery.Recording

sealed interface RetryHint {
    data class Seconds(
        val value: Long,
    ) : RetryHint

    data object Unspecified : RetryHint
}

sealed interface LastFmRead {
    data class Observed(
        val observation: Observation,
    ) : LastFmRead

    data class RateLimited(
        val retryAfter: RetryHint,
    ) : LastFmRead

    data object AuthenticationRequired : LastFmRead

    data object IdentityMismatch : LastFmRead

    data object MissingPlaycount : LastFmRead

    data object NotFound : LastFmRead

    data object Unavailable : LastFmRead

    data object InvalidResponse : LastFmRead
}

/** Owns the HTTP client, but not the supplied engine. Never logs key-bearing URLs. */
class LastFmClient(
    engine: HttpClientEngine,
    private val apiKey: String,
    private val observedAt: () -> String,
) : AutoCloseable {
    private val client = HttpClient(engine) { followRedirects = false }

    override fun close() = client.close()

    init {
        require(apiKey.isNotBlank())
    }

    suspend fun observation(recording: Recording): LastFmRead =
        try {
            val response =
                client.get(ENDPOINT) {
                    parameter("method", "track.getInfo")
                    parameter("track", recording.title)
                    parameter("artist", recording.artist)
                    parameter("autocorrect", 0)
                    parameter("api_key", apiKey)
                    parameter("format", "json")
                }
            when (response.status) {
                HttpStatusCode.OK -> {
                    decode(recording, response.bodyAsText())
                }

                HttpStatusCode.TooManyRequests -> {
                    LastFmRead.RateLimited(retryHint(response.headers[HttpHeaders.RetryAfter]))
                }

                HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> {
                    LastFmRead.AuthenticationRequired
                }

                HttpStatusCode.NotFound -> {
                    LastFmRead.NotFound
                }

                else -> {
                    LastFmRead.Unavailable
                }
            }
        } catch (_: IOException) {
            LastFmRead.Unavailable
        }

    private fun decode(
        recording: Recording,
        body: String,
    ): LastFmRead {
        val wire =
            try {
                json.decodeFromString<TrackEnvelope>(body)
            } catch (_: SerializationException) {
                return LastFmRead.InvalidResponse
            }
        return wire.error?.let(::providerError)
            ?: wire.track?.toRead(recording)
            ?: LastFmRead.InvalidResponse
    }

    private fun WireTrack.toRead(recording: Recording): LastFmRead {
        if (!recording.title.sameIdentityText(name) || !recording.artist.sameIdentityText(artist.name)) {
            return LastFmRead.IdentityMismatch
        }
        val count = playcount?.content?.toLongOrNull()?.takeIf { it >= 0 }
        return if (count == null) {
            LastFmRead.MissingPlaycount
        } else {
            LastFmRead.Observed(Observation(GLOBAL_PLAYCOUNT, recording.id, count, observedAt()))
        }
    }

    private companion object {
        private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
        private val GLOBAL_PLAYCOUNT = Metric("last.fm", "global-playcount")
        private val json = Json { ignoreUnknownKeys = true }
    }
}

private const val INVALID_REQUEST = 6
private const val INVALID_API_KEY = 10
private const val SERVICE_OFFLINE = 11
private const val TEMPORARY_FAILURE = 16
private const val SUSPENDED_API_KEY = 26
private const val RATE_LIMIT_EXCEEDED = 29

private fun providerError(code: Int): LastFmRead =
    when (code) {
        INVALID_REQUEST -> LastFmRead.InvalidResponse
        INVALID_API_KEY, SUSPENDED_API_KEY -> LastFmRead.AuthenticationRequired
        SERVICE_OFFLINE, TEMPORARY_FAILURE -> LastFmRead.Unavailable
        RATE_LIMIT_EXCEEDED -> LastFmRead.RateLimited(RetryHint.Unspecified)
        else -> LastFmRead.InvalidResponse
    }

private fun retryHint(header: String?): RetryHint =
    header
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it >= 0 }
        ?.let(RetryHint::Seconds) ?: RetryHint.Unspecified

private val whitespace = Regex("\\s+")

private fun String.sameIdentityText(other: String): Boolean =
    trim().replace(whitespace, " ").equals(other.trim().replace(whitespace, " "), ignoreCase = true)

@Serializable
private data class TrackEnvelope(
    val track: WireTrack? = null,
    val error: Int? = null,
)

@Serializable
private data class WireTrack(
    val name: String,
    val artist: WireArtist,
    @SerialName("playcount") val playcount: JsonPrimitive? = null,
)

@Serializable
private data class WireArtist(
    val name: String,
)
