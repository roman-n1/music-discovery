package music.discovery.desktop

import actron.core.Action
import music.discovery.DiscoveredTrack
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import java.util.UUID

internal sealed interface DiscoveryAction : Action {
    data object OpenCsv : DiscoveryAction

    data class Imported(
        val result: CsvInput,
    ) : DiscoveryAction

    data object ApproveCatalog : DiscoveryAction

    data object CancelLookup : DiscoveryAction

    data class CatalogRead(
        val request: UUID,
        val result: PublicRead<List<RecordingCandidate>>,
    ) : DiscoveryAction

    data class Select(
        val request: UUID,
        val id: RecordingMbid,
    ) : DiscoveryAction

    data class Skip(
        val request: UUID,
    ) : DiscoveryAction

    data object ApproveCounts : DiscoveryAction

    data object CancelCounts : DiscoveryAction

    data class CountsRead(
        val request: UUID,
        val result: PublicRead<List<DiscoveredTrack>>,
    ) : DiscoveryAction

    data object Retry : DiscoveryAction

    data object Save : DiscoveryAction

    data class Saved(
        val result: FileOutcome,
    ) : DiscoveryAction

    data object LoadDraft : DiscoveryAction

    data object SaveDraft : DiscoveryAction

    data object DeleteDraft : DiscoveryAction

    data object ContinueDraft : DiscoveryAction

    data class DraftLoaded(
        val result: DraftLoad,
    ) : DiscoveryAction

    data class DraftWritten(
        val result: DraftWrite,
    ) : DiscoveryAction

    data class DraftDeleted(
        val result: DraftWrite,
    ) : DiscoveryAction

    data object Reset : DiscoveryAction
}
