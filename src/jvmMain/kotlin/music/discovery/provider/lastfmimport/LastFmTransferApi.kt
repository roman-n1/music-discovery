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
import io.ktor.http.isSuccess
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal class TransferKey(val key: String, val secret: String)
internal class TransferSession(val account: String, val key: String)

internal enum class TransferError { Pro, SignIn, Pending, Limited, Rejected, Unknown }

internal sealed interface TransferReply<out T> {
    data class Ready<T>(val value: T) : TransferReply<T>

    data class Failed(val error: TransferError) : TransferReply<Nothing>
}

internal class LastFmTransferApi(
    engine: HttpClientEngine,
    private val key: TransferKey,
) : AutoCloseable {
    private val client = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) { requestTimeoutMillis = TIMEOUT_MS }
    }

    fun approvalUrl(token: String): URI {
        require(key.key.matches(opaque) && token.matches(opaque))
        return URI("https://www.last.fm/api/auth/?api_key=${key.key}&token=$token")
    }

    suspend fun token(): TransferReply<String> =
        request("auth.getToken", emptyMap(), TransferMethod.Public) { it.child("token")?.content()?.takeIf(opaque::matches) }

    suspend fun session(token: String): TransferReply<TransferSession> =
        request("auth.getSession", mapOf("token" to token), TransferMethod.Signed) { root ->
            root.child("session")?.toSession()
        }

    suspend fun recent(account: String, start: Instant, end: Instant, page: Int): TransferReply<DestinationPage> =
        request(
            "user.getRecentTracks",
            mapOf(
                "user" to account, "from" to start.epochSecond.toString(), "to" to end.epochSecond.toString(),
                "page" to page.toString(), "limit" to "100",
            ),
            TransferMethod.Public,
        ) { root -> root.child("recenttracks")?.toPage(account, page) }

    suspend fun love(session: TransferSession, track: TransferTrack): TransferReply<Unit> =
        request("track.love", track.fields(session), TransferMethod.Write) { Unit }

    suspend fun scrobble(session: TransferSession, play: TransferPlay): TransferReply<Unit> {
        val response = request(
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
        val parameters = if (kind == TransferMethod.Public) unsigned else unsigned + ("api_sig" to sign(unsigned, key.secret))
        return try {
            val response = if (kind == TransferMethod.Write) {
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

internal data class DestinationPage(
    val count: Int,
    val pages: Int,
    val plays: List<DestinationPlay>,
)

internal data class DestinationPlay(
    val identity: Pair<String, String>,
    val timestamp: Long,
)

private fun Element.toPage(account: String, page: Int): DestinationPage? {
    val count = nonNegative("total")
    val pages = nonNegative("totalPages")
    val samePage = getAttribute("user").equals(account, ignoreCase = true) && getAttribute("page").toIntOrNull() == page
    if (!samePage || count == null || pages == null) return null
    val items = children("track").filterNot { it.getAttribute("nowplaying") == "true" }
    val plays = items.mapNotNull(Element::destinationPlay)
    return DestinationPage(count, pages, plays).takeIf { items.size == plays.size }
}

private fun Element.destinationPlay(): DestinationPlay? {
    val title = child("name")?.content()
    val artist = child("artist")?.content()
    val timestamp = child("date")?.getAttribute("uts")?.toLongOrNull()
    return if (title == null || artist == null || timestamp == null) {
        null
    } else {
        DestinationPlay(TransferTrack(artist, title).identity(), timestamp)
    }
}

private fun Element.acknowledge(timestamp: Long): TransferReply<Unit>? {
    val row = child("scrobble") ?: return null
    val code = row.child("ignoredMessage")?.getAttribute("code")
    val accepted = getAttribute("accepted")
    val ignored = getAttribute("ignored")
    val sameTime = row.child("timestamp")?.content()?.toLongOrNull() == timestamp
    val didAccept = accepted == "1" && ignored == "0"
    val didReject = accepted == "0" && ignored == "1"
    return when {
        didAccept && sameTime && code == "0" -> TransferReply.Ready(Unit)
        didReject && code == "5" -> failed(TransferError.Limited)
        didReject && code in ignoredCodes -> failed(TransferError.Rejected)
        else -> null
    }
}

private fun Element.toSession(): TransferSession? {
    val account = child("name")?.content()
    val session = child("key")?.content()?.takeIf(opaque::matches)
    return if (account == null || session == null) null else TransferSession(account, session)
}

private fun importStatus(status: HttpStatusCode, root: Element?): TransferError {
    val provider = root?.takeIf { it.getAttribute("status") == "failed" }?.child("error")?.getAttribute("code")
    return when {
        provider == "33" -> TransferError.Pro
        provider == "14" -> TransferError.Pending
        provider == "29" || status == HttpStatusCode.TooManyRequests -> TransferError.Limited
        provider in loginCodes || status == HttpStatusCode.Unauthorized -> TransferError.SignIn
        provider in rejectedCodes -> TransferError.Rejected
        else -> TransferError.Unknown
    }
}

private fun <T : Any> decodeTransferResponse(
    status: HttpStatusCode,
    root: Element?,
    decode: (Element) -> T?,
): TransferReply<T> =
    if (status.isSuccess() && root?.getAttribute("status") == "ok") {
        decode(root)?.let { TransferReply.Ready(it) } ?: failed(TransferError.Unknown)
    } else {
        failed(importStatus(status, root))
    }

private fun TransferTrack.fields(session: TransferSession): Map<String, String> =
    mapOf("artist" to artist, "track" to title, "sk" to session.key)

private fun parseTransferXml(body: String): Element? {
    if (body.length > MAX_RESPONSE) return null
    val factory = DocumentBuilderFactory.newDefaultInstance().apply {
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    }
    return try {
        val builder = factory.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }
        builder.parse(InputSource(StringReader(body))).documentElement.takeIf { it.tagName == "lfm" }
    } catch (_: SAXException) {
        null
    }
}

private fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }

private fun Element.child(name: String): Element? = children(name).singleOrNull()

private fun Element.nonNegative(name: String): Int? = getAttribute(name).toIntOrNull()?.takeIf { it >= 0 }

private fun Element.content(): String? = textContent?.takeIf { it.isNotBlank() }

private fun failed(error: TransferError) = TransferReply.Failed(error)

internal fun sign(values: Map<String, String>, secret: String): String {
    val bytes = (values.toSortedMap().entries.joinToString("") { (name, value) -> name + value } + secret).encodeToByteArray()
    return try {
        HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes))
    } finally {
        bytes.fill(0)
    }
}

private val opaque = Regex("[a-zA-Z0-9]{1,128}")
private val loginCodes = setOf("4", "9", "10", "13", "15", "26")
private val rejectedCodes = setOf("2", "3", "5", "6", "7")
private val ignoredCodes = setOf("1", "2", "3", "4")
private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
private const val TIMEOUT_MS = 15_000L
private const val MAX_RESPONSE = 512_000
