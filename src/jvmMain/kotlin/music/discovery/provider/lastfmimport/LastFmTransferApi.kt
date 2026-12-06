package music.discovery.provider.lastfmimport

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import org.w3c.dom.Element
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

internal class TransferKey(
    val key: String,
    val secret: String,
)

internal class TransferSession(
    val account: String,
    val key: String,
)

internal enum class TransferError { Pro, SignIn, Pending, Limited, Rejected, Unknown }

internal sealed interface TransferReply<out T> {
    data class Ready<T>(
        val value: T,
    ) : TransferReply<T>

    data class Failed(
        val error: TransferError,
    ) : TransferReply<Nothing>
}

internal class LastFmTransferApi(
    engine: HttpClientEngine,
    private val key: TransferKey,
) : AutoCloseable {
    private val client =
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = TIMEOUT_MS }
        }

    fun approvalUrl(token: String): URI {
        require(key.key.matches(transferOpaque) && token.matches(transferOpaque))
        return URI("https://www.last.fm/api/auth/?api_key=${key.key}&token=$token")
    }

    suspend fun token(): TransferReply<String> =
        request("auth.getToken", emptyMap(), TransferMethod.Public) { root ->
            root.child("token")?.content()?.takeIf(transferOpaque::matches)
        }

    suspend fun session(token: String): TransferReply<TransferSession> =
        request("auth.getSession", mapOf("token" to token), TransferMethod.Signed) { root ->
            root.child("session")?.toSession()
        }

    suspend fun recent(
        account: String,
        start: Instant,
        end: Instant,
        page: Int,
    ): TransferReply<DestinationPage> =
        request(
            "user.getRecentTracks",
            mapOf(
                "user" to account,
                "from" to start.epochSecond.toString(),
                "to" to end.epochSecond.toString(),
                "page" to page.toString(),
                "limit" to "100",
            ),
            TransferMethod.Public,
        ) { root -> root.child("recenttracks")?.toPage(account, page) }

    suspend fun love(
        session: TransferSession,
        track: TransferTrack,
    ): TransferReply<Unit> = request("track.love", track.fields(session), TransferMethod.Write) { Unit }

    suspend fun scrobble(
        session: TransferSession,
        play: TransferPlay,
    ): TransferReply<Unit> {
        val response =
            request(
                "track.scrobble",
                play.track.fields(session) + ("timestamp" to play.start.epochSecond.toString()),
                TransferMethod.Write,
            ) { root -> root.child("scrobbles")?.acknowledge(play.start.epochSecond) }
        return when (response) {
            is TransferReply.Failed -> response
            is TransferReply.Ready -> response.value
        }
    }

    override fun close() = client.close()

    private suspend fun <T : Any> request(
        method: String,
        fields: Map<String, String>,
        kind: TransferMethod,
        decode: (Element) -> T?,
    ): TransferReply<T> {
        val unsigned = fields + mapOf("method" to method, "api_key" to key.key)
        val parameters =
            if (kind == TransferMethod.Public) {
                unsigned
            } else {
                unsigned + ("api_sig" to sign(unsigned, key.secret))
            }
        return try {
            val response =
                if (kind == TransferMethod.Write) {
                    client.post(ENDPOINT) {
                        val body = Parameters.build { parameters.forEach { (key, value) -> append(key, value) } }
                        setBody(FormDataContent(body))
                    }
                } else {
                    client.get(ENDPOINT) { parameters.forEach { (key, value) -> parameter(key, value) } }
                }
            val root = parseTransferXml(response.bodyAsText())
            decodeTransferResponse(response.status, root, decode)
        } catch (_: IOException) {
            failed(TransferError.Unknown)
        }
    }
}

private enum class TransferMethod { Public, Signed, Write }

private fun TransferTrack.fields(session: TransferSession): Map<String, String> =
    mapOf("artist" to artist, "track" to title, "sk" to session.key)

private fun failed(error: TransferError) = TransferReply.Failed(error)

internal fun sign(
    values: Map<String, String>,
    secret: String,
): String {
    val material = values.toSortedMap().entries.joinToString("") { (name, value) -> name + value }
    val bytes = (material + secret).encodeToByteArray()
    return try {
        HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes))
    } finally {
        bytes.fill(0)
    }
}

internal val transferOpaque = Regex("[a-zA-Z0-9]{1,128}")
private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
private const val TIMEOUT_MS = 15_000L
