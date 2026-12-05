package music.discovery.provider

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.io.IOException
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
    ) : LastFmFailure

    data object AuthenticationRequired : LastFmFailure

    data object IdentityMismatch : LastFmFailure

    data object MissingPlaycount : LastFmRead

    data object NotFound : LastFmFailure

    data object Unavailable : LastFmFailure

    data object InvalidResponse : LastFmFailure
}

sealed interface LastFmFailure :
    LastFmRead,
    LastFmAlbumRead

/** Owns the HTTP client, but not the supplied engine. Never logs key-bearing URLs. */
class LastFmClient(
    engine: HttpClientEngine,
    private val apiKey: String,
    private val observedAt: () -> String,
) : AutoCloseable {
    private val client =
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = LAST_FM_TIMEOUT_MS }
        }

    override fun close() = client.close()

    init {
        require(apiKey.isNotBlank())
    }

    suspend fun observation(recording: Recording): LastFmRead {
        val canonical = recording.id.namespace == "musicbrainz"
        val mbid = recording.id.value.lowercase()
        if (canonical && !validLastFmMbid(mbid)) return LastFmRead.IdentityMismatch
        val response = if (canonical) payload("track.getInfo") { parameter("mbid", mbid) } else trackPayload(recording)
        return when (response) {
            is LastFmPayload.Body -> decode(recording, response.text)
            is LastFmPayload.Failed -> response.reason
        }
    }

    internal suspend fun album(request: LastFmAlbumRequest): LastFmAlbumRead =
        when (
            val result =
                payload("album.getInfo") {
                    parameter("mbid", request.releaseMbid)
                }
        ) {
            is LastFmPayload.Body -> decodeLastFmAlbum(request, result.text)
            is LastFmPayload.Failed -> result.reason
        }

    private suspend fun trackPayload(recording: Recording): LastFmPayload =
        payload("track.getInfo") {
            parameter("track", recording.title)
            parameter("artist", recording.artist)
            parameter("autocorrect", 0)
        }

    private suspend fun payload(
        method: String,
        parameters: HttpRequestBuilder.() -> Unit,
    ): LastFmPayload =
        try {
            val response =
                client.get(ENDPOINT) {
                    parameter("method", method)
                    parameter("api_key", apiKey)
                    parameter("format", "json")
                    parameters()
                }
            when (response.status) {
                HttpStatusCode.OK -> {
                    LastFmPayload.Body(response.bodyAsText())
                }

                HttpStatusCode.TooManyRequests -> {
                    val hint = retryHint(response.headers[HttpHeaders.RetryAfter])
                    LastFmPayload.Failed(LastFmRead.RateLimited(hint))
                }

                HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> {
                    LastFmPayload.Failed(LastFmRead.AuthenticationRequired)
                }

                HttpStatusCode.NotFound -> {
                    LastFmPayload.Failed(LastFmRead.NotFound)
                }

                else -> {
                    LastFmPayload.Failed(LastFmRead.Unavailable)
                }
            }
        } catch (_: IOException) {
            LastFmPayload.Failed(LastFmRead.Unavailable)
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
        val id = recording.id
        val titleMatches = recording.title.sameIdentityText(name)
        val artistMatches = recording.artist.sameIdentityText(artist.name)
        val idMatches = id.namespace != "musicbrainz" || mbid.equals(id.value, ignoreCase = true)
        if (!titleMatches || !artistMatches || !idMatches) return LastFmRead.IdentityMismatch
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

private sealed interface LastFmPayload {
    data class Body(
        val text: String,
    ) : LastFmPayload

    data class Failed(
        val reason: LastFmFailure,
    ) : LastFmPayload
}

private const val LAST_FM_TIMEOUT_MS = 15_000L
private const val INVALID_REQUEST = 6
private const val INVALID_API_KEY = 10
private const val SERVICE_OFFLINE = 11
private const val TEMPORARY_FAILURE = 16
private const val SUSPENDED_API_KEY = 26
private const val RATE_LIMIT_EXCEEDED = 29

internal fun providerError(code: Int): LastFmFailure =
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

internal fun String.sameIdentityText(other: String): Boolean =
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
    val mbid: String = "",
)

@Serializable
private data class WireArtist(
    val name: String,
)
