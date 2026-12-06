package music.discovery.provider.lastfmimport

import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal data class DestinationPage(
    val count: Int,
    val pages: Int,
    val plays: List<DestinationPlay>,
)

internal data class DestinationPlay(
    val identity: Pair<String, String>,
    val timestamp: Long,
)

internal fun Element.toPage(
    account: String,
    page: Int,
): DestinationPage? {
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

internal fun Element.acknowledge(timestamp: Long): TransferReply<Unit>? {
    val row = child("scrobble") ?: return null
    val code = row.child("ignoredMessage")?.getAttribute("code")
    val accepted = getAttribute("accepted")
    val ignored = getAttribute("ignored")
    val sameTime = row.child("timestamp")?.content()?.toLongOrNull() == timestamp
    val didAccept = accepted == "1" && ignored == "0"
    val didReject = accepted == "0" && ignored == "1"
    return when {
        didAccept && sameTime && code == "0" -> TransferReply.Ready(Unit)
        didReject && code == "5" -> TransferReply.Failed(TransferError.Limited)
        didReject && code in ignoredCodes -> TransferReply.Failed(TransferError.Rejected)
        else -> null
    }
}

internal fun Element.toSession(): TransferSession? {
    val account = child("name")?.content()
    val session = child("key")?.content()?.takeIf(transferOpaque::matches)
    return if (account == null || session == null) null else TransferSession(account, session)
}

private fun importStatus(
    status: HttpStatusCode,
    root: Element?,
): TransferError {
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

internal fun <T : Any> decodeTransferResponse(
    status: HttpStatusCode,
    root: Element?,
    decode: (Element) -> T?,
): TransferReply<T> =
    if (status.isSuccess() && root?.getAttribute("status") == "ok") {
        decode(root)?.let { TransferReply.Ready(it) } ?: TransferReply.Failed(TransferError.Unknown)
    } else {
        TransferReply.Failed(importStatus(status, root))
    }

internal fun parseTransferXml(body: String): Element? {
    if (body.length > MAX_RESPONSE) return null
    val factory =
        DocumentBuilderFactory.newDefaultInstance().apply {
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

internal fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }

internal fun Element.child(name: String): Element? = children(name).singleOrNull()

private fun Element.nonNegative(name: String): Int? = getAttribute(name).toIntOrNull()?.takeIf { it >= 0 }

internal fun Element.content(): String? = textContent?.takeIf { it.isNotBlank() }

private val loginCodes = setOf("4", "9", "10", "13", "15", "26")
private val rejectedCodes = setOf("2", "3", "5", "6", "7")
private val ignoredCodes = setOf("1", "2", "3", "4")
private const val MAX_RESPONSE = 512_000
