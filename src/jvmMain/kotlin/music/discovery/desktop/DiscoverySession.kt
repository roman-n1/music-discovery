package music.discovery.desktop

import music.discovery.CatalogRow
import music.discovery.ConfirmedCsvTrack
import music.discovery.DiscoveredTrack
import music.discovery.DiscoveryReport
import music.discovery.LocalPlaylist
import music.discovery.LocalTrack
import music.discovery.OmittedCsvTrack
import music.discovery.OmittedReason
import music.discovery.confirmCsvTracks
import music.discovery.persistence.ReviewCheckpoint
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import music.discovery.provider.RetryHint
import java.time.Instant
import java.util.UUID

internal data class DiscoverySession(
    val input: LocalPlaylist,
    val confirmed: List<ConfirmedCsvTrack> = emptyList(),
    val omitted: List<OmittedCsvTrack> = emptyList(),
) {
    val completed = confirmed.size + omitted.size

    fun checkpoint(): ReviewCheckpoint = ReviewCheckpoint(input, confirmed, omitted)

    fun confirm(
        track: LocalTrack,
        candidates: List<RecordingCandidate>,
        id: RecordingMbid,
    ): DiscoverySession {
        val row = CatalogRow(track, PublicRead.Available(candidates))
        val accepted = confirmCsvTracks(listOf(row), mapOf(track.row to id)).single()
        return copy(confirmed = confirmed + accepted)
    }

    fun omit(
        track: LocalTrack,
        reason: OmittedReason,
    ): DiscoverySession = copy(omitted = omitted + OmittedCsvTrack(track, reason))

    fun report(tracks: List<DiscoveredTrack>): DiscoveryReport =
        DiscoveryReport(
            tracks = tracks,
            omitted = omitted,
            rejected = input.rejected,
            duplicateCandidates = input.duplicateCandidates,
        )
}

internal sealed interface DiscoveryState {
    data object Start : DiscoveryState

    data object Importing : DiscoveryState

    data class ImportFailed(
        val reason: InputProblem,
    ) : DiscoveryState

    data class CatalogConsent(
        val session: DiscoverySession,
    ) : DiscoveryState

    data class Advancing(
        val session: DiscoverySession,
    ) : DiscoveryState {
        val hasMore: Boolean get() = session.completed < session.input.tracks.size
    }

    data class LookingUp(
        val session: DiscoverySession,
        val request: UUID = UUID.randomUUID(),
    ) : DiscoveryState {
        val track = session.input.tracks[session.completed]
    }

    data class CatalogFailed(
        val session: DiscoverySession,
        val failure: ReadFailure,
    ) : DiscoveryState

    data class Review(
        val session: DiscoverySession,
        val track: LocalTrack,
        val candidates: List<RecordingCandidate>,
        val request: UUID,
    ) : DiscoveryState

    data class CountConsent(
        val session: DiscoverySession,
    ) : DiscoveryState

    data class Counting(
        val session: DiscoverySession,
        val request: UUID = UUID.randomUUID(),
    ) : DiscoveryState

    data class CountsFailed(
        val session: DiscoverySession,
        val failure: ReadFailure,
    ) : DiscoveryState

    data class NoSelections(
        val session: DiscoverySession,
    ) : DiscoveryState

    data class Preview(
        val report: DiscoveryReport,
        val outcome: FileOutcome = FileOutcome.NoSelection,
    ) : DiscoveryState

    data class Saving(
        val report: DiscoveryReport,
    ) : DiscoveryState
}

internal data class ReadFailure(
    val problem: PublicRead.Failure,
    val received: Instant,
) {
    fun allowsRetry(now: Instant): Boolean =
        when (problem) {
            PublicRead.Unavailable, PublicRead.InvalidResponse -> {
                true
            }

            is PublicRead.Throttled -> {
                java.time.Duration
                    .between(received, now)
                    .seconds >= problem.retrySeconds
            }
        }
}

internal val PublicRead.Throttled.retrySeconds: Long
    get() =
        when (val hint = retryAfter) {
            is RetryHint.Seconds -> hint.value
            RetryHint.Unspecified -> 60L
        }
