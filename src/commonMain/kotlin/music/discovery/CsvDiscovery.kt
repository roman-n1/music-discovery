package music.discovery

import kotlinx.serialization.Serializable
import music.discovery.provider.CatalogQuery
import music.discovery.provider.ListenCounts
import music.discovery.provider.MAX_LISTENBRAINZ_BATCH
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid

internal data class CatalogRow(
    val track: LocalTrack,
    val lookup: PublicRead<List<RecordingCandidate>>,
)

@Serializable
internal data class ConfirmedCsvTrack(
    val source: LocalTrack,
    val recording: RecordingCandidate,
)

@Serializable
internal data class DiscoveredTrack(
    val confirmed: ConfirmedCsvTrack,
    val evidence: ListenCounts,
    val observedAt: String,
)

internal const val MAX_CATALOG_ROWS = 25

internal suspend fun lookupCsvRows(
    tracks: List<LocalTrack>,
    discovery: OpenDiscovery,
): List<CatalogRow> {
    require(tracks.size in 1..MAX_CATALOG_ROWS)
    val searched = mutableMapOf<CatalogQuery, PublicRead<List<RecordingCandidate>>>()
    return tracks.map { track ->
        val query = CatalogQuery(track.title, track.artist, track.album)
        CatalogRow(track, searched.getOrPut(query) { discovery.candidates(query) })
    }
}

internal fun confirmCsvTracks(
    rows: List<CatalogRow>,
    selection: Map<Int, RecordingMbid>,
): List<ConfirmedCsvTrack> {
    val rowNumbers = rows.mapTo(mutableSetOf()) { it.track.row }
    require(rowNumbers.containsAll(selection.keys)) { "Selection references unknown rows" }
    return rows.mapNotNull { row ->
        val id = selection[row.track.row] ?: return@mapNotNull null
        val candidates = (row.lookup as? PublicRead.Available)?.value.orEmpty()
        val recording =
            requireNotNull(candidates.singleOrNull { it.id == id }) {
                "Selected recording is not a candidate for CSV record ${row.track.row}"
            }
        ConfirmedCsvTrack(row.track, recording)
    }
}

internal suspend fun enrichCsvTracks(
    confirmed: List<ConfirmedCsvTrack>,
    discovery: OpenDiscovery,
    now: () -> String,
): PublicRead<List<DiscoveredTrack>> {
    require(confirmed.isNotEmpty()) { "Confirm at least one recording before requesting counts" }
    val observations = mutableMapOf<RecordingMbid, Pair<ListenCounts, String>>()
    val batches = confirmed.map { it.recording.id }.distinct().chunked(MAX_LISTENBRAINZ_BATCH)
    for (batch in batches) {
        when (val result = discovery.listenCounts(batch).validated(batch)) {
            is PublicRead.Available -> {
                val timestamp = now()
                result.value.forEach { (id, counts) -> observations[id] = counts to timestamp }
            }

            is PublicRead.Failure -> {
                return result
            }
        }
    }
    return PublicRead.Available(
        confirmed.map { track ->
            val (counts, timestamp) = observations.getValue(track.recording.id)
            DiscoveredTrack(track, counts, timestamp)
        },
    )
}

private fun PublicRead<Map<RecordingMbid, ListenCounts>>.validated(
    requested: List<RecordingMbid>,
): PublicRead<Map<RecordingMbid, ListenCounts>> =
    if (this is PublicRead.Available && value.keys != requested.toSet()) PublicRead.InvalidResponse else this

@Serializable
internal data class OmittedCsvTrack(
    val track: LocalTrack,
    val reason: OmittedReason,
)

@Serializable
internal enum class OmittedReason { NoCandidate, Skipped }
