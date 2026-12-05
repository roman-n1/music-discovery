package music.discovery.provider.spotify

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import music.discovery.provider.RetryHint

internal sealed interface SpotifyReply {
    data class Body(
        val value: String,
    ) : SpotifyReply

    data class Denied(
        val reason: SpotifyProblem,
    ) : SpotifyReply

    data object Failed : SpotifyReply
}

internal val spotifyWireJson = Json { ignoreUnknownKeys = true }

internal inline fun <reified T> String.decodeSpotify(): T? =
    try {
        spotifyWireJson.decodeFromString<T>(this)
    } catch (_: SerializationException) {
        null
    }

internal fun providerRejection(
    status: HttpStatusCode,
    retryAfter: String?,
    body: String,
): SpotifyReply =
    when (status) {
        HttpStatusCode.Unauthorized -> SpotifyReply.Denied(SpotifyProblem.AuthenticationRequired)
        HttpStatusCode.Forbidden -> SpotifyReply.Denied(SpotifyProblem.Forbidden)
        HttpStatusCode.NotFound -> SpotifyReply.Denied(SpotifyProblem.NotFound)
        HttpStatusCode.TooManyRequests -> SpotifyReply.Denied(throttle(retryAfter, body))
        HttpStatusCode.BadRequest -> SpotifyReply.Denied(SpotifyProblem.InvalidResponse)
        else -> SpotifyReply.Failed
    }

private fun throttle(
    retryAfter: String?,
    body: String,
): SpotifyProblem =
    if (body.decodeSpotify<SpotifyErrorEnvelope>()?.error?.reason == "QUOTA_EXCEEDED") {
        SpotifyProblem.QuotaExceeded
    } else {
        val seconds = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        SpotifyProblem.Throttled(seconds?.let(RetryHint::Seconds) ?: RetryHint.Unspecified)
    }

@Serializable
private data class SpotifyErrorEnvelope(
    val error: SpotifyError,
)

@Serializable
private data class SpotifyError(
    val reason: String = "",
)
