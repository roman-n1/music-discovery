package music.discovery.provider.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import kotlinx.io.IOException
import music.discovery.credential.CredentialMaterial

private const val SPOTIFY_BASE = "https://api.spotify.com/v1"
private const val DEADLINE_MS = 15_000L
private val bearerPattern = Regex("[A-Za-z0-9._~+/=-]+")

/** One credential context per adapter. The caller owns the engine and credential material. */
internal class SpotifyWireClient(
    engine: HttpClientEngine,
    private val token: CredentialMaterial,
) : AutoCloseable {
    private val client =
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = DEADLINE_MS }
        }

    suspend fun account(): SpotifyReply = get(listOf("me"))

    suspend fun playlist(id: String): SpotifyReply =
        get(listOf("playlists", id)) {
            parameter("fields", "id,snapshot_id")
        }

    suspend fun playlistPrivacy(id: String): SpotifyReply =
        get(listOf("playlists", id)) {
            parameter("fields", "id,snapshot_id,public")
        }

    suspend fun page(
        id: String,
        offset: Int,
    ): SpotifyReply =
        get(listOf("playlists", id, "items")) {
            parameter("fields", "offset,total,next,items(is_local,item(uri,type,linked_from))")
            parameter("limit", SPOTIFY_PAGE_LIMIT)
            parameter("offset", offset)
        }

    suspend fun append(
        id: String,
        items: List<SpotifyTrackUri>,
    ): SpotifyReply {
        val body = SpotifyAppendBody(items.map { it.value })
        return request(HttpMethod.Post, listOf("playlists", id, "items"), HttpStatusCode.Created) {
            contentType(ContentType.Application.Json)
            setBody(spotifyWireJson.encodeToString(body))
        }
    }

    suspend fun searchExact(
        isrc: ExactIsrc,
        offset: Int,
    ): SpotifyReply {
        if (offset !in 0..SPOTIFY_SEARCH_MAX_OFFSET) return SpotifyReply.Denied(SpotifyProblem.ReadBudgetExceeded)
        return get(listOf("search")) {
            parameter("q", "isrc:${isrc.value}")
            parameter("type", "track")
            parameter("limit", SPOTIFY_SEARCH_LIMIT)
            parameter("offset", offset)
        }
    }

    suspend fun track(uri: SpotifyTrackUri): SpotifyReply = get(listOf("tracks", uri.value.substringAfterLast(':')))

    suspend fun createPlaylist(name: NewPlaylistName): SpotifyReply =
        request(HttpMethod.Post, listOf("me", "playlists"), HttpStatusCode.Created) {
            contentType(ContentType.Application.Json)
            val body = SpotifyNewPlaylistBody(name.value, publicPlaylist = false, collaborative = false)
            setBody(spotifyWireJson.encodeToString(body))
        }

    override fun close() = client.close()

    private suspend fun get(
        path: List<String>,
        configureRequest: HttpRequestBuilder.() -> Unit = {},
    ): SpotifyReply = request(HttpMethod.Get, path, HttpStatusCode.OK, configureRequest)

    private suspend fun request(
        verb: HttpMethod,
        path: List<String>,
        expected: HttpStatusCode,
        configureRequest: HttpRequestBuilder.() -> Unit,
    ): SpotifyReply {
        val bearer = token.withBytes { it.decodeToString() }
        if (!bearerPattern.matches(bearer)) return SpotifyReply.Denied(SpotifyProblem.AuthenticationRequired)
        return try {
            val response =
                client.request(SPOTIFY_BASE) {
                    method = verb
                    url { appendPathSegments(path) }
                    bearerAuth(bearer)
                    configureRequest()
                }
            val status = response.status
            when (status) {
                expected -> {
                    SpotifyReply.Body(response.bodyAsText())
                }

                HttpStatusCode.TooManyRequests -> {
                    val hint = response.headers[HttpHeaders.RetryAfter]
                    providerRejection(status, hint, response.bodyAsText())
                }

                else -> {
                    providerRejection(status, null, "")
                }
            }
        } catch (_: IOException) {
            SpotifyReply.Failed
        }
    }
}
