package music.discovery.provider

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

@Serializable
@JvmInline
internal value class RecordingMbid(
    val value: String,
) {
    init {
        require(pattern.matches(value)) { "Invalid MusicBrainz recording ID" }
    }

    private companion object {
        private val pattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}

internal data class CatalogQuery(
    val title: String,
    val artist: String,
    val album: String,
) {
    init {
        require(title.isNotBlank() && artist.isNotBlank())
    }
}

@Serializable
internal data class RecordingCandidate(
    val id: RecordingMbid,
    val title: String,
    val artistCredit: String,
    val disambiguation: String,
    val releases: List<String>,
)

@Serializable
internal sealed interface ListenCounts {
    @Serializable
    data class Observed(
        val listens: Long,
        val listeners: Long,
    ) : ListenCounts

    @Serializable
    data object Missing : ListenCounts
}

internal sealed interface PublicRead<out T> {
    data class Available<T>(
        val value: T,
    ) : PublicRead<T>

    sealed interface Failure : PublicRead<Nothing>

    data class Throttled(
        val retryAfter: RetryHint,
    ) : Failure

    data object Unavailable : Failure

    data object InvalidResponse : Failure
}

internal interface OpenDiscovery : AutoCloseable {
    suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>>

    suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>>
}
