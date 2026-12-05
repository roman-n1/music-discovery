package music.discovery.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import music.discovery.Playlist
import music.discovery.RecordingId
import music.discovery.provider.RecordingMbid
import music.discovery.provider.recordingMbidOrNull
import music.discovery.provider.spotify.SpotifyCatalogSelection
import music.discovery.provider.spotify.SpotifyTrackUri
import java.util.UUID

internal data class DraftTrackRef(
    val revision: UUID,
    val index: Int,
)

internal data class DraftRecording(
    val ref: DraftTrackRef,
    val title: String,
    val artists: String,
    val mbid: RecordingMbid?,
    val sourceId: RecordingId,
    val chosen: SpotifyTrackUri? = null,
)

internal data class SpotifyAwardDraft(
    val title: String,
    val tracks: List<DraftRecording>,
) {
    val additions: List<SpotifyTrackUri>
        get() = tracks.mapNotNull(DraftRecording::chosen)

    val unresolved: Int
        get() = tracks.size - additions.size
}

/** An application-owned, in-memory bridge between recipe, catalog and append components. */
internal class SpotifyAwardDraftShelf {
    private val current = MutableStateFlow<SpotifyAwardDraft?>(null)
    val state = current.asStateFlow()

    fun stage(playlist: Playlist) {
        val before = current.value
        if (before?.represents(playlist) == true) return
        val revision = UUID.randomUUID()
        val tracks =
            playlist.tracks.mapIndexed { index, picked ->
                val recording = picked.recording
                val source = recording.id
                val mbid = source.value.takeIf { source.namespace == "musicbrainz" }?.let(::recordingMbidOrNull)
                DraftRecording(DraftTrackRef(revision, index), recording.title, recording.artist, mbid, source)
            }
        current.value = SpotifyAwardDraft(playlist.title, tracks)
    }

    fun recording(ref: DraftTrackRef): DraftRecording? {
        val row = current.value?.tracks?.getOrNull(ref.index)
        return row?.takeIf { it.ref == ref }
    }

    fun remember(
        ref: DraftTrackRef,
        verified: SpotifyCatalogSelection.Confirmed,
    ): Boolean {
        while (true) {
            val before = current.value ?: return false
            val updated = before.withVerified(ref, verified)
            if (updated == null || current.compareAndSet(before, updated)) return updated != null
        }
    }
}

private fun SpotifyAwardDraft.withVerified(
    ref: DraftTrackRef,
    verified: SpotifyCatalogSelection.Confirmed,
): SpotifyAwardDraft? {
    val expected = tracks.getOrNull(ref.index)
    return expected?.takeIf { it.ref == ref }?.let {
        val next = tracks.toMutableList()
        next[ref.index] = expected.copy(chosen = verified.candidate.uri)
        copy(tracks = next)
    }
}

private fun SpotifyAwardDraft.represents(playlist: Playlist): Boolean =
    title == playlist.title && tracks.map(DraftRecording::sourceId) == playlist.tracks.map { it.recording.id }
