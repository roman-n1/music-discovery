package music.discovery.provider.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import kotlinx.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import music.discovery.credential.CredentialMaterial

private const val TOKEN_ENDPOINT = "https://accounts.spotify.com/api/token"
private const val TOKEN_TIMEOUT_MS = 15_000L
private val tokenJson = Json { ignoreUnknownKeys = true }

internal sealed interface SpotifyTokenResult {
    data class Granted(
        val tokens: SpotifyTokens,
    ) : SpotifyTokenResult

    data object Rejected : SpotifyTokenResult

    data object InsufficientScope : SpotifyTokenResult

    data object InvalidResponse : SpotifyTokenResult

    data object Unavailable : SpotifyTokenResult
}

internal class SpotifyTokens(
    val access: CredentialMaterial,
    val refresh: CredentialMaterial,
    val lifetimeSeconds: Long,
) : AutoCloseable {
    override fun close() {
        access.close()
        refresh.close()
    }

    override fun toString(): String = "SpotifyTokens(<redacted>)"
}

/** One explicit exchange, no retry, no provider body or credential in outcomes. */
internal class SpotifyTokenClient(
    engine: HttpClientEngine,
) : AutoCloseable {
    private val client =
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = TOKEN_TIMEOUT_MS }
        }

    suspend fun exchange(
        session: SpotifyPkce,
        code: CredentialMaterial,
    ): SpotifyTokenResult =
        try {
            val reply = client.submitForm(TOKEN_ENDPOINT, parameters(session, code))
            when (reply.status) {
                HttpStatusCode.OK -> {
                    decode(reply.bodyAsText())
                }

                HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> {
                    SpotifyTokenResult.Rejected
                }

                else -> {
                    SpotifyTokenResult.Unavailable
                }
            }
        } catch (_: IOException) {
            SpotifyTokenResult.Unavailable
        }

    override fun close() = client.close()
}

private fun parameters(
    session: SpotifyPkce,
    code: CredentialMaterial,
): Parameters =
    Parameters.build {
        append("grant_type", "authorization_code")
        append("client_id", session.clientId)
        append("redirect_uri", session.redirect.toString())
        append("code", code.withBytes { it.decodeToString() })
        append("code_verifier", session.withVerifier { it.decodeToString() })
    }

private fun decode(body: String): SpotifyTokenResult {
    val response =
        try {
            tokenJson.decodeFromString<TokenWire>(body)
        } catch (_: SerializationException) {
            return SpotifyTokenResult.InvalidResponse
        }
    val scope =
        response.scope
            .split(' ')
            .filter { it.isNotEmpty() }
            .toSet()
    return when {
        !response.tokenType.equals("Bearer", ignoreCase = true) -> {
            SpotifyTokenResult.InvalidResponse
        }

        response.access.isBlank() || response.refresh.isBlank() || response.expiresIn <= 0 -> {
            SpotifyTokenResult.InvalidResponse
        }

        !scope.containsAll(spotifyPrivateScopes) -> {
            SpotifyTokenResult.InsufficientScope
        }

        else -> {
            val tokens = SpotifyTokens(response.access.material(), response.refresh.material(), response.expiresIn)
            SpotifyTokenResult.Granted(tokens)
        }
    }
}

private fun String.material(): CredentialMaterial {
    val bytes = encodeToByteArray()
    return try {
        CredentialMaterial(bytes)
    } finally {
        bytes.fill(0)
    }
}

@Serializable
private data class TokenWire(
    @SerialName("access_token") val access: String,
    @SerialName("refresh_token") val refresh: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("token_type") val tokenType: String,
    val scope: String,
)
