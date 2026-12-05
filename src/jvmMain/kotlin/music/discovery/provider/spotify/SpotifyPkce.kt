package music.discovery.provider.spotify

import io.ktor.http.URLBuilder
import io.ktor.http.Url
import music.discovery.credential.CredentialMaterial
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal const val SPOTIFY_CALLBACK_PATH = "/oauth/spotify"
private const val SPOTIFY_AUTHORIZE = "https://accounts.spotify.com/authorize"
private const val TOKEN_BYTES = 32
private const val MAX_QUERY_CHARS = 8_192
private const val MAX_PORT = 65_535
private val encoder = Base64.getUrlEncoder().withoutPadding()
private val random = SecureRandom()
private val clientIdPattern = Regex("[a-fA-F0-9]{32}")
internal val spotifyPrivateScopes = setOf("playlist-read-private", "playlist-modify-private")

internal sealed interface AuthorizationReturn {
    data class Granted(
        val code: CredentialMaterial,
    ) : AuthorizationReturn

    data object Denied : AuthorizationReturn

    data object Unrecognized : AuthorizationReturn

    data object TimedOut : AuthorizationReturn

    data object Closed : AuthorizationReturn
}

/** Short-lived public-client challenge; verifier/code must not enter UI state or logs. */
internal class SpotifyPkce private constructor(
    val authorizationUrl: Url,
    val redirect: URI,
    val clientId: String,
    private val stateDigest: ByteArray,
    private val verifier: CredentialMaterial,
) : AutoCloseable {
    fun accept(request: URI): AuthorizationReturn {
        val raw = request.rawQuery
        if (request.rawPath != SPOTIFY_CALLBACK_PATH || raw == null || raw.length > MAX_QUERY_CHARS) {
            return AuthorizationReturn.Unrecognized
        }
        val fields = parameters(raw)
        val state = fields["state"]?.singleOrNull().orEmpty()
        val decoded = digest(state)
        return if (MessageDigest.isEqual(stateDigest, decoded)) response(fields) else AuthorizationReturn.Unrecognized
    }

    fun <T> withVerifier(work: (ByteArray) -> T): T = verifier.withBytes(work)

    override fun close() = verifier.close()

    override fun toString(): String = "SpotifyPkce(<redacted>)"

    companion object {
        fun create(
            clientId: String,
            port: Int,
        ): SpotifyPkce {
            require(isSpotifyClientId(clientId))
            require(port in 1..MAX_PORT)
            val redirect = URI("http://127.0.0.1:$port$SPOTIFY_CALLBACK_PATH")
            val state = randomWord()
            val verifier = randomWord()
            val url = authorizationUrl(clientId, redirect, state, spotifyChallenge(verifier))
            val bytes = verifier.toByteArray(StandardCharsets.US_ASCII)
            return try {
                SpotifyPkce(url, redirect, clientId, digest(state), CredentialMaterial(bytes))
            } finally {
                bytes.fill(0)
            }
        }
    }
}

internal fun isSpotifyClientId(value: String): Boolean = clientIdPattern.matches(value)

internal fun spotifyChallenge(verifier: String): String = encoder.encodeToString(digest(verifier))

private fun randomWord(): String {
    val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
    return try {
        encoder.encodeToString(bytes)
    } finally {
        bytes.fill(0)
    }
}

private fun digest(value: String): ByteArray {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    return MessageDigest.getInstance("SHA-256").digest(bytes)
}

private fun authorizationUrl(
    clientId: String,
    redirect: URI,
    state: String,
    challenge: String,
): Url =
    URLBuilder(SPOTIFY_AUTHORIZE)
        .apply {
            parameters.append("client_id", clientId)
            parameters.append("response_type", "code")
            parameters.append("redirect_uri", redirect.toString())
            parameters.append("scope", spotifyPrivateScopes.joinToString(" "))
            parameters.append("state", state)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
        }.build()

private fun parameters(query: String): Map<String, List<String>> =
    try {
        val pairs =
            query.split('&').map { parameter ->
                val pair = parameter.split('=', limit = 2)
                require(pair.size == 2)
                val (key, value) = pair
                URLDecoder.decode(key, StandardCharsets.UTF_8) to URLDecoder.decode(value, StandardCharsets.UTF_8)
            }
        pairs.groupBy({ it.first }, { it.second })
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }

private fun response(fields: Map<String, List<String>>): AuthorizationReturn =
    when {
        fields["error"] == listOf("access_denied") && "code" !in fields -> AuthorizationReturn.Denied
        "error" in fields -> AuthorizationReturn.Unrecognized
        else -> grant(fields["code"]?.singleOrNull().orEmpty())
    }

private fun grant(code: String): AuthorizationReturn {
    if (code.isBlank() || code.any(Char::isISOControl)) return AuthorizationReturn.Unrecognized
    val bytes = code.toByteArray(StandardCharsets.UTF_8)
    return try {
        AuthorizationReturn.Granted(CredentialMaterial(bytes))
    } finally {
        bytes.fill(0)
    }
}
