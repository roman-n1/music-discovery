package music.discovery.provider.lastfmimport

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException

internal data class TransferTrack(
    val artist: String,
    val title: String,
) {
    fun identity(): Pair<String, String> = artist.trim().lowercase() to title.trim().lowercase()
}

internal data class TransferPlay(
    val track: TransferTrack,
    val start: Instant,
)

internal data class TransferPlan(
    val likes: List<TransferTrack>,
    val plays: List<TransferPlay>,
    val excluded: Int,
) {
    val count: Int get() = likes.size + plays.size
}

internal class SpotifyArchiveDraft {
    private val likes = mutableListOf<TransferTrack>()
    private val plays = mutableListOf<TransferPlay>()
    private var rows = 0

    fun addLibrary(text: String) {
        val source = archiveJson.decodeFromString<SpotifyLibrary>(text)
        rows += source.tracks.size
        for (row in source.tracks) {
            if (row.uri.isSpotifyTrack()) matchingTrack(row.artist, row.title)?.let(likes::add)
        }
    }

    fun addHistory(text: String) {
        val source = archiveJson.decodeFromString<List<SpotifyListen>>(text)
        rows += source.size
        plays += source.mapNotNull(SpotifyListen::toPlay)
    }

    fun preview(now: Instant): TransferPlan {
        val knownLikes = likes.distinctBy(TransferTrack::identity)
        val knownPlays = plays.filter { it.start.inTransferWindow(now) }.distinctBy {
            it.track.identity() to it.start.epochSecond
        }.sortedBy(TransferPlay::start)
        return TransferPlan(knownLikes, knownPlays, rows - knownLikes.size - knownPlays.size)
    }
}

private fun SpotifyListen.toPlay(): TransferPlay? {
    val isMusic = incognito == false && uri.isSpotifyTrack() && episode == null
    val duration = playedMillis ?: 0
    val finished = !skipped.orFalse() && reasonEnd == "trackdone"
    val minimum = if (finished) MIN_COMPLETE_PLAY else MIN_OTHER_PLAY
    val start = timestamp?.spotifyInstant()?.takeIf { duration in minimum..MAX_PLAY }?.minusMillis(duration)
    val track = matchingTrack(artist, title)
    return if (isMusic && start != null && track != null) TransferPlay(track, start) else null
}

private fun Boolean?.orFalse(): Boolean = this == true

private fun matchingTrack(artist: String?, title: String?): TransferTrack? =
    if (artist.isNullOrBlank() || title.isNullOrBlank()) null else TransferTrack(artist.trim(), title.trim())

private fun String?.isSpotifyTrack(): Boolean = this?.startsWith("spotify:track:") == true

private fun String.spotifyInstant(): Instant? =
    try {
        Instant.parse(this).takeUnless { it.isBefore(Instant.EPOCH) }
    } catch (_: DateTimeParseException) {
        null
    }

internal fun Instant.inTransferWindow(now: Instant): Boolean = !isBefore(now.minus(TRANSFER_WINDOW)) && !isAfter(now)

private val archiveJson = Json { ignoreUnknownKeys = true }
private val TRANSFER_WINDOW = Duration.ofDays(14)
private const val MIN_COMPLETE_PLAY = 30_001L
private const val MIN_OTHER_PLAY = 240_000L
private const val MAX_PLAY = 86_400_000L

@Serializable
private data class SpotifyLibrary(val tracks: List<SpotifySavedTrack>)

@Serializable
private data class SpotifySavedTrack(
    val artist: String? = null,
    @SerialName("track") val title: String? = null,
    val uri: String? = null,
)

@Serializable
private data class SpotifyListen(
    @SerialName("ts") val timestamp: String? = null,
    @SerialName("ms_played") val playedMillis: Long? = null,
    @SerialName("master_metadata_album_artist_name") val artist: String? = null,
    @SerialName("master_metadata_track_name") val title: String? = null,
    @SerialName("spotify_track_uri") val uri: String? = null,
    @SerialName("spotify_episode_uri") val episode: String? = null,
    @SerialName("incognito_mode") val incognito: Boolean? = null,
    @SerialName("reason_end") val reasonEnd: String? = null,
    val skipped: Boolean? = null,
)
