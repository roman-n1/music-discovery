package music.discovery.provider

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

private const val MAX_CANDIDATES = 20
private const val MAX_RECORDING_CODES = 64
internal const val MAX_LISTENBRAINZ_BATCH = 25
private const val REQUEST_TIMEOUT_MS = 15_000L

internal class MetaBrainzClient(
    engine: HttpClientEngine,
    private val userAgent: String,
) : OpenDiscovery,
    RecordingCodeLookup {
    private val client =
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
        }
    private val catalogLock = Mutex()

    init {
        require(userAgent.isNotBlank())
    }

    override fun close() = client.close()

    override suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>> =
        catalogLock.withLock {
            // One in-flight request, with at least one second between consecutive starts.
            delay(1.seconds)
            read {
                val response =
                    client.get("https://musicbrainz.org/ws/2/recording") {
                        header(HttpHeaders.UserAgent, userAgent)
                        parameter("query", query.musicBrainzQuery())
                        parameter("fmt", "json")
                        parameter("limit", MAX_CANDIDATES)
                    }
                if (response.status == HttpStatusCode.ServiceUnavailable) {
                    PublicRead.Throttled(response.retryHint())
                } else {
                    response.decode { body -> decodeCandidates(body) }
                }
            }
        }

    override suspend fun recordingCodes(mbid: RecordingMbid): PublicRead<RecordingCodes> =
        catalogLock.withLock {
            delay(1.seconds)
            read {
                val response =
                    client.get("https://musicbrainz.org/ws/2/recording/${mbid.value}") {
                        header(HttpHeaders.UserAgent, userAgent)
                        parameter("inc", "isrcs")
                        parameter("fmt", "json")
                    }
                if (response.status == HttpStatusCode.ServiceUnavailable) {
                    PublicRead.Throttled(response.retryHint())
                } else {
                    response.decode { body -> decodeRecordingCodes(body, mbid) }
                }
            }
        }

    override suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>> {
        val ids = confirmed.distinct()
        require(ids.size in 1..MAX_LISTENBRAINZ_BATCH)
        return read {
            client
                .post("https://api.listenbrainz.org/1/popularity/recording") {
                    header(HttpHeaders.UserAgent, userAgent)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(PopularityRequest(ids.map { it.value })))
                }.decode { body -> decodeListenCounts(body, ids) }
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }

private suspend fun <T> read(operation: suspend () -> PublicRead<T>): PublicRead<T> =
    try {
        operation()
    } catch (_: IOException) {
        PublicRead.Unavailable
    } catch (_: SerializationException) {
        PublicRead.InvalidResponse
    } catch (_: IllegalArgumentException) {
        PublicRead.InvalidResponse
    }

private suspend fun <T> HttpResponse.decode(parser: (String) -> T): PublicRead<T> =
    when (status) {
        HttpStatusCode.OK -> PublicRead.Available(parser(bodyAsText()))
        HttpStatusCode.TooManyRequests -> PublicRead.Throttled(retryHint())
        else -> PublicRead.Unavailable
    }

private fun HttpResponse.retryHint(): RetryHint =
    headers[HttpHeaders.RetryAfter]
        ?.toLongOrNull()
        ?.takeIf { it >= 0 }
        ?.let(RetryHint::Seconds)
        ?: RetryHint.Unspecified

private fun CatalogQuery.musicBrainzQuery(): String =
    buildString {
        append("recording:${title.phrase()} AND artist:${artist.phrase()}")
        if (album.isNotBlank()) append(" AND release:${album.phrase()}")
    }

private fun String.phrase(): String = "\"" + trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

private fun decodeCandidates(body: String): List<RecordingCandidate> {
    val wire = json.decodeFromString<CatalogResults>(body)
    require(wire.recordings.size <= MAX_CANDIDATES)
    return wire.recordings
        .map { recording ->
            val credit = recording.artistCredit.joinToString("") { it.name + it.joinPhrase }
            require(recording.title.isNotBlank() && credit.isNotBlank())
            RecordingCandidate(
                RecordingMbid(recording.id),
                recording.title,
                credit,
                recording.disambiguation,
                recording.releases.map { it.title },
            )
        }.distinctBy { it.id }
}

private fun decodeRecordingCodes(
    body: String,
    requested: RecordingMbid,
): RecordingCodes {
    val wire = json.decodeFromString<RecordingCodesWire>(body)
    require(RecordingMbid(wire.id) == requested && wire.isrcs.size <= MAX_RECORDING_CODES)
    val codes = wire.isrcs.map { requireNotNull(RecordingCode.parse(it)) }.distinct()
    return RecordingCodes(requested, codes)
}

@Serializable
private data class RecordingCodesWire(
    val id: String,
    val isrcs: List<String> = emptyList(),
)

private fun decodeListenCounts(
    body: String,
    requested: List<RecordingMbid>,
): Map<RecordingMbid, ListenCounts> {
    val counts = json.decodeFromString<List<WireCounts>>(body)
    require(counts.size == requested.size && counts.map { it.recording }.toSet() == requested.map { it.value }.toSet())
    return counts.associate { RecordingMbid(it.recording) to it.toCounts() }
}

@Serializable
private data class CatalogResults(
    val recordings: List<WireRecording>,
)

@Serializable
private data class WireRecording(
    val id: String,
    val title: String,
    val disambiguation: String = "",
    @SerialName("artist-credit") val artistCredit: List<WireCredit>,
    val releases: List<WireRelease> = emptyList(),
)

@Serializable
private data class WireCredit(
    val name: String,
    @SerialName("joinphrase") val joinPhrase: String = "",
)

@Serializable
private data class WireRelease(
    val title: String,
)

@Serializable
private data class PopularityRequest(
    @SerialName("recording_mbids") val recordings: List<String>,
)

@Serializable
private data class WireCounts(
    @SerialName("recording_mbid") val recording: String,
    @SerialName("total_listen_count") val listens: Long?,
    @SerialName("total_user_count") val listeners: Long?,
) {
    fun toCounts(): ListenCounts {
        if (listens == null && listeners == null) return ListenCounts.Missing
        require(listens != null && listeners != null && listens >= 0 && listeners >= 0)
        return ListenCounts.Observed(listens, listeners)
    }
}
