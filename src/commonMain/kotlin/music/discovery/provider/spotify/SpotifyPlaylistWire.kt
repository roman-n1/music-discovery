package music.discovery.provider.spotify

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

@Serializable
internal data class SpotifyProfileWire(
    @SerialName("account_id") val accountId: String,
)

@Serializable
internal data class SpotifyPlaylistWire(
    val id: String,
    @SerialName("snapshot_id") val version: String,
    @SerialName("public") val publicPlaylist: Boolean? = null,
)

@Serializable
internal data class SpotifySnapshotWire(
    @SerialName("snapshot_id") val version: String,
)

@Serializable
internal data class SpotifyPageWire(
    val offset: Int,
    val total: Int,
    val next: String?,
    val items: List<SpotifyPageItemWire>,
)

@Serializable
internal data class SpotifyPageItemWire(
    @SerialName("is_local") val local: Boolean,
    val item: SpotifyTrackWire?,
)

@Serializable
internal data class SpotifyTrackWire(
    val uri: String,
    val type: String,
    @SerialName("linked_from") val original: JsonElement? = null,
)

@Serializable
internal data class SpotifyAppendBody(
    val uris: List<String>,
)

internal fun SpotifyPageWire.toPage(expectedOffset: Int): PlaylistPage? {
    val count = items.size
    val countValid = total >= offset && count <= total - offset && count <= SPOTIFY_PAGE_LIMIT
    val positionValid = offset == expectedOffset && countValid && (count > 0 || total == 0)
    val expectingMore = offset + count < total
    if (!positionValid || expectingMore != !next.isNullOrBlank()) return null
    val tracks = items.mapNotNull { it.canonicalTrack() }
    return if (tracks.size == count) PlaylistPage(offset, total, tracks) else null
}

private fun SpotifyPageItemWire.canonicalTrack(): SpotifyTrackUri? {
    val record = item ?: return null
    val relinked = record.original != null && record.original != JsonNull
    return try {
        if (!local && record.type == "track" && !relinked) SpotifyTrackUri(record.uri) else null
    } catch (_: IllegalArgumentException) {
        null
    }
}
