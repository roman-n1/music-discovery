package music.discovery.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

internal data class LastFmAlbumRequest(
    val releaseMbid: String,
    val title: String,
    val artist: String,
    val expectedTrackCount: Int,
) {
    init {
        require(validLastFmMbid(releaseMbid))
        require(expectedTrackCount > 0)
        require(title.isNotBlank() && artist.isNotBlank())
    }
}

sealed interface LastFmAlbumRead {
    data class Available(
        val tracks: List<LastFmAlbumTrack>,
        val catalogUrl: String,
    ) : LastFmAlbumRead

    data object IncompleteTracklist : LastFmAlbumRead
}

data class LastFmAlbumTrack(
    val position: Int,
    val title: String,
    val artist: String,
)

internal fun decodeLastFmAlbum(
    request: LastFmAlbumRequest,
    body: String,
): LastFmAlbumRead {
    val envelope =
        try {
            albumJson.decodeFromString<AlbumEnvelope>(body)
        } catch (_: SerializationException) {
            return LastFmRead.InvalidResponse
        }
    return envelope.error?.let(::providerError)
        ?: envelope.album?.validate(request)
        ?: LastFmRead.InvalidResponse
}

private fun WireAlbum.validate(request: LastFmAlbumRequest): LastFmAlbumRead {
    val matchesTitle = request.title.sameIdentityText(name)
    val matchesArtist = request.artist.sameIdentityText(artist)
    if (mbid != request.releaseMbid || !matchesTitle || !matchesArtist) {
        return LastFmRead.IdentityMismatch
    }
    val entries = tracks?.entries.orEmpty()
    val ordered = entries.mapNotNull { it.toTrack() }.sortedBy { it.position }
    val followsOrder = ordered.withIndex().all { (index, track) -> track.position == index + 1 }
    val hasExpectedCount = ordered.size == request.expectedTrackCount
    val link = url.replaceFirst("http://www.last.fm/", "https://www.last.fm/")
    return when {
        ordered.size != entries.size || !hasExpectedCount || !followsOrder -> LastFmAlbumRead.IncompleteTracklist
        !link.isCatalogUrl() -> LastFmRead.InvalidResponse
        else -> LastFmAlbumRead.Available(ordered, link)
    }
}

private fun String.isCatalogUrl(): Boolean = startsWith("https://www.last.fm/music/") && none { it.isISOControl() }

private fun WireAlbumTrack.toTrack(): LastFmAlbumTrack? {
    val rank = position?.rank?.content?.toIntOrNull() ?: return null
    return if (rank > 0 && name.isNotBlank() && artist.name.isNotBlank()) {
        LastFmAlbumTrack(rank, name, artist.name)
    } else {
        null
    }
}

internal fun validLastFmMbid(value: String): Boolean = mbidPattern.matches(value)

private val mbidPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val albumJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class AlbumEnvelope(
    val error: Int? = null,
    val album: WireAlbum? = null,
)

@Serializable
private data class WireAlbum(
    val mbid: String = "",
    val name: String,
    val artist: String,
    val url: String = "",
    val tracks: WireAlbumTracks? = null,
)

@Serializable
private data class WireAlbumTracks(
    @SerialName("track") val entries: List<WireAlbumTrack> = emptyList(),
)

@Serializable
private data class WireAlbumTrack(
    val name: String,
    val artist: WireAlbumArtist,
    @SerialName("@attr") val position: WireAlbumRank? = null,
)

@Serializable
private data class WireAlbumArtist(
    val name: String,
)

@Serializable
private data class WireAlbumRank(
    val rank: JsonPrimitive,
)
