package music.discovery

import music.discovery.provider.ListenCounts
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RetryHint
import java.io.BufferedReader
import java.io.PrintStream

internal enum class DiscoveryOutcome { Saved, Cancelled, Failed }

internal class DiscoveryTerminal(
    private val input: BufferedReader,
    private val output: PrintStream,
) {
    fun line(text: String) = output.println(text)

    fun showInput(source: LocalPlaylist) {
        line("Accepted CSV records: ${source.tracks.size}; rejected: ${source.rejected.size}.")
        source.rejected.forEach { line("Record ${it.row}: ${it.problem}") }
        source.duplicateCandidates.forEach { line("Possible duplicates, preserved: records ${it.joinToString()}") }
    }

    fun confirm(prompt: String): Boolean = answer(prompt)?.equals("yes", ignoreCase = true) == true

    fun choose(candidates: List<RecordingCandidate>): CandidateChoice {
        candidates.forEachIndexed { index, candidate -> line("${index + 1}. ${candidate.label()}") }
        var choice = readChoice(candidates)
        while (choice == CandidateChoice.Invalid) {
            line("Choose a listed number, 'skip' or 'cancel'.")
            choice = readChoice(candidates)
        }
        return choice
    }

    private fun readChoice(candidates: List<RecordingCandidate>): CandidateChoice {
        val entry = answer("Enter a candidate number, 'skip' or 'cancel':")
        return when (entry?.lowercase()) {
            null, "cancel" -> {
                CandidateChoice.Cancel
            }

            "skip" -> {
                CandidateChoice.Skip
            }

            else -> {
                val index = entry.toIntOrNull()?.takeIf { it in 1..candidates.size }
                index?.let { CandidateChoice.Accept(candidates[it - 1]) } ?: CandidateChoice.Invalid
            }
        }
    }

    private fun answer(prompt: String): String? {
        line(prompt)
        output.flush()
        return input.readLine()?.trim()
    }
}

internal sealed interface CandidateChoice {
    data object Cancel : CandidateChoice

    data object Skip : CandidateChoice

    data object Invalid : CandidateChoice

    data class Accept(
        val candidate: RecordingCandidate,
    ) : CandidateChoice
}

private fun RecordingCandidate.label(): String =
    listOf(title, artistCredit, disambiguation, releases.joinToString())
        .filter { it.isNotBlank() }
        .joinToString(" / ") { it.forTerminal() } + " [${id.value}]"

private fun String.forTerminal(): String = map { if (it.isISOControl()) ' ' else it }.joinToString("")

internal suspend fun reviewAndExport(
    source: LocalPlaylist,
    discovery: OpenDiscovery,
    terminal: DiscoveryTerminal,
    now: () -> String,
    save: (DiscoveryReport) -> Unit,
): DiscoveryOutcome =
    when (val reviewed = reviewRows(source.tracks, discovery, terminal)) {
        RowReview.Cancelled -> DiscoveryOutcome.Cancelled
        RowReview.Failed -> DiscoveryOutcome.Failed
        is RowReview.Completed -> fetchAndExport(source, reviewed, discovery, terminal, now, save)
    }

private sealed interface RowReview {
    data object Cancelled : RowReview

    data object Failed : RowReview

    data class Completed(
        val confirmed: List<ConfirmedCsvTrack>,
        val omitted: List<OmittedCsvTrack>,
    ) : RowReview
}

private suspend fun reviewRows(
    tracks: List<LocalTrack>,
    discovery: OpenDiscovery,
    terminal: DiscoveryTerminal,
): RowReview {
    val confirmed = mutableListOf<ConfirmedCsvTrack>()
    val omitted = mutableListOf<OmittedCsvTrack>()
    for (track in tracks) {
        when (val result = reviewRow(track, discovery, terminal)) {
            is SingleReview.Confirm -> confirmed += result.track
            is SingleReview.Omit -> omitted += result.track
            is SingleReview.Stop -> return result.reason
        }
    }
    return RowReview.Completed(confirmed, omitted)
}

private sealed interface SingleReview {
    data class Confirm(
        val track: ConfirmedCsvTrack,
    ) : SingleReview

    data class Omit(
        val track: OmittedCsvTrack,
    ) : SingleReview

    data class Stop(
        val reason: RowReview,
    ) : SingleReview
}

private suspend fun reviewRow(
    track: LocalTrack,
    discovery: OpenDiscovery,
    terminal: DiscoveryTerminal,
): SingleReview {
    terminal.line("Record ${track.row}: ${track.title.forTerminal()} / ${track.artist.forTerminal()}")
    val lookup = terminal.retryUnavailable("MusicBrainz") { lookupCsvRows(listOf(track), discovery).single().lookup }
    val candidates = (lookup as? PublicRead.Available)?.value ?: return SingleReview.Stop(RowReview.Failed)
    return if (candidates.isEmpty()) {
        terminal.line("No candidates.")
        SingleReview.Omit(OmittedCsvTrack(track, OmittedReason.NoCandidate))
    } else {
        when (val choice = terminal.choose(candidates)) {
            CandidateChoice.Cancel -> {
                SingleReview.Stop(RowReview.Cancelled)
            }

            CandidateChoice.Skip -> {
                SingleReview.Omit(OmittedCsvTrack(track, OmittedReason.Skipped))
            }

            is CandidateChoice.Accept -> {
                val row = CatalogRow(track, lookup)
                val selection = confirmCsvTracks(listOf(row), mapOf(track.row to choice.candidate.id))
                SingleReview.Confirm(selection.single())
            }

            CandidateChoice.Invalid -> {
                error("Terminal returned an invalid choice")
            }
        }
    }
}

private suspend fun fetchAndExport(
    source: LocalPlaylist,
    reviewed: RowReview.Completed,
    discovery: OpenDiscovery,
    terminal: DiscoveryTerminal,
    now: () -> String,
    save: (DiscoveryReport) -> Unit,
): DiscoveryOutcome {
    if (reviewed.confirmed.isEmpty()) {
        terminal.line("No confirmed recordings; nothing was exported.")
        return DiscoveryOutcome.Cancelled
    }
    val result = terminal.retryUnavailable("ListenBrainz") { enrichCsvTracks(reviewed.confirmed, discovery, now) }
    return when (result) {
        is PublicRead.Available -> {
            result.value.forEach { track ->
                terminal.line("Record ${track.confirmed.source.row}: ListenBrainz: ${track.evidence.label()}")
            }
            if (terminal.confirm("Export ${result.value.size} confirmed recordings? [yes/no]")) {
                save(DiscoveryReport(result.value, reviewed.omitted, source.rejected, source.duplicateCandidates))
                DiscoveryOutcome.Saved
            } else {
                DiscoveryOutcome.Cancelled
            }
        }

        is PublicRead.Failure -> {
            DiscoveryOutcome.Failed
        }
    }
}

private fun ListenCounts.label(): String =
    when (this) {
        ListenCounts.Missing -> "no evidence"
        is ListenCounts.Observed -> "$listens listens, $listeners listeners"
    }

private suspend fun <T> DiscoveryTerminal.retryUnavailable(
    service: String,
    step: suspend () -> PublicRead<T>,
): PublicRead<T> {
    var result = step()
    while (result == PublicRead.Unavailable && confirm("$service is unavailable. Retry this step? [yes/no]")) {
        result = step()
    }
    when (result) {
        is PublicRead.Available -> {}

        PublicRead.Unavailable -> {
            line("$service is unavailable. Nothing was exported.")
        }

        PublicRead.InvalidResponse -> {
            line("$service returned invalid data. Nothing was exported.")
        }

        is PublicRead.Throttled -> {
            val hint =
                when (val delay = result.retryAfter) {
                    is RetryHint.Seconds -> "Wait at least ${delay.value} seconds."
                    RetryHint.Unspecified -> "Try again later."
                }
            line("$service rate limited this request. $hint Nothing was exported.")
        }
    }
    return result
}
