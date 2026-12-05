package music.discovery.desktop

import music.discovery.DiscoveredTrack
import music.discovery.LocalTrack
import music.discovery.OmittedCsvTrack
import music.discovery.OmittedReason
import music.discovery.provider.ListenCounts
import music.discovery.provider.RecordingCandidate

private const val MAX_RELEASE_LABELS = 3

internal fun RecordingCandidate.describe(): String =
    listOf(title, artistCredit, disambiguation, releases.take(MAX_RELEASE_LABELS).joinToString())
        .filter { it.isNotBlank() }
        .joinToString(" / ") + " [${id.value}]"

internal fun LocalTrack.describe(): String = desktopText("record", row, title, artist, album)

internal fun OmittedCsvTrack.describe(): String {
    val key =
        when (reason) {
            OmittedReason.NoCandidate -> "noCandidate"
            OmittedReason.Skipped -> "skipped"
        }
    return desktopText(key, track.row, track.title)
}

internal fun DiscoveredTrack.describe(): String {
    val observation =
        when (val counts = evidence) {
            ListenCounts.Missing -> desktopText("noEvidence")
            is ListenCounts.Observed -> desktopText("observation", counts.listens, counts.listeners)
        }
    val recording = confirmed.recording
    return desktopText("observationLine", recording.title, recording.artistCredit, observation, observedAt)
}
