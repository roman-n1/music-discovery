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
    ): SpotifyTokenResult = request(parameters(session, code), TokenRequest.Initial)

    suspend fun refresh(
        clientId: String,
        refresh: CredentialMaterial,
    ): SpotifyTokenResult {
        if (!isSpotifyClientId(clientId)) return SpotifyTokenResult.InvalidResponse
        val form =
            Parameters.build {
                append("grant_type", "refresh_token")
                append("client_id", clientId)
                append("refresh_token", refresh.withBytes { it.decodeToString() })
            }
        return request(form, TokenRequest.Refresh(refresh))
    }

    private suspend fun request(
        form: Parameters,
        context: TokenRequest,
    ): SpotifyTokenResult =
        try {
            val reply = client.submitForm(TOKEN_ENDPOINT, form)
            when (reply.status) {
                HttpStatusCode.OK -> {
                    decode(reply.bodyAsText(), context)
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

private sealed interface TokenRequest {
    data object Initial : TokenRequest

    data class Refresh(
        val previous: CredentialMaterial,
    ) : TokenRequest
}

private fun decode(
    body: String,
    context: TokenRequest,
): SpotifyTokenResult {
    val response =
        try {
            tokenJson.decodeFromString<TokenWire>(body)
        } catch (_: SerializationException) {
            return SpotifyTokenResult.InvalidResponse
        }
    val fieldsValid = response.tokenType.equals("Bearer", ignoreCase = true)
    return when {
        !fieldsValid || response.access.isBlank() || response.expiresIn <= 0 -> SpotifyTokenResult.InvalidResponse
        !response.hasScopes(context) -> SpotifyTokenResult.InsufficientScope
        else -> response.result(context)
    }
}

private fun TokenWire.hasScopes(context: TokenRequest): Boolean {
    val scope = scope
    return if (scope == null) {
        context is TokenRequest.Refresh
    } else {
        scope
            .split(' ')
            .filter { it.isNotEmpty() }
            .toSet()
            .containsAll(spotifyPrivateScopes)
    }
}

private fun TokenWire.result(context: TokenRequest): SpotifyTokenResult {
    val replacement =
        when (context) {
            TokenRequest.Initial -> {
                refresh?.takeIf(String::isNotBlank)?.material()
            }

            is TokenRequest.Refresh -> {
                val newToken = refresh
                if (newToken == null) {
                    context.previous.withBytes { CredentialMaterial(it) }
                } else {
                    newToken.takeIf(String::isNotBlank)?.material()
                }
            }
        } ?: return SpotifyTokenResult.InvalidResponse
    return SpotifyTokenResult.Granted(SpotifyTokens(access.material(), replacement, expiresIn))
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
    @SerialName("refresh_token") val refresh: String? = null,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("token_type") val tokenType: String,
    val scope: String? = null,
)
