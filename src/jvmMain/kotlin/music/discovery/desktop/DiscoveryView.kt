package music.discovery.desktop

import music.discovery.CsvProblem
import music.discovery.MAX_CATALOG_ROWS
import music.discovery.provider.PublicRead
import java.text.MessageFormat
import java.util.ResourceBundle

private val desktopStrings = ResourceBundle.getBundle("desktop")

internal fun desktopText(
    key: String,
    vararg values: Any,
): String = MessageFormat.format(desktopStrings.getString(key), *values)

internal data class DiscoveryView(
    val heading: String,
    val details: List<String> = emptyList(),
    val buttons: List<DiscoveryButton> = emptyList(),
)

internal data class DiscoveryButton(
    val label: String,
    val action: DiscoveryAction,
)

internal fun button(
    key: String,
    action: DiscoveryAction,
) = DiscoveryButton(desktopText(key), action)

private val open = button("openCsv", DiscoveryAction.OpenCsv)
private val reset = button("startOver", DiscoveryAction.Reset)
private val retry = button("retry", DiscoveryAction.Retry)

internal fun DiscoveryState.toView(): DiscoveryView =
    when (this) {
        DiscoveryState.Start -> {
            val intro = desktopText("intro", MAX_CATALOG_ROWS)
            DiscoveryView(desktopText("discovery"), listOf(intro), listOf(open, loadDraftButton))
        }

        DiscoveryState.Importing, is DiscoveryState.Advancing, is DiscoveryState.Saving -> {
            DiscoveryView(desktopText("reviewProgress"))
        }

        is DiscoveryState.ImportFailed -> {
            DiscoveryView(desktopText("importFailed"), listOf(reason.describe()), listOf(open))
        }

        is DiscoveryState.CatalogConsent -> {
            DiscoveryView(
                desktopText("catalogConsent"),
                listOf(desktopText("catalogPrivacy")) + session.describeInput(),
                listOf(button("approveCatalog", DiscoveryAction.ApproveCatalog), saveDraftButton, reset),
            )
        }

        is DiscoveryState.LookingUp -> {
            DiscoveryView(
                desktopText("catalogProgress", session.completed + 1, session.input.tracks.size),
                listOf(track.describe()),
                listOf(button("cancel", DiscoveryAction.CancelLookup)),
            )
        }

        is DiscoveryState.CatalogFailed -> {
            val failedTrack = session.input.tracks[session.completed]
            failure.describe("MusicBrainz", listOf(failedTrack.describe()))
        }

        is DiscoveryState.Review -> {
            reviewView()
        }

        is DiscoveryState.CountConsent -> {
            DiscoveryView(
                desktopText("countConsent"),
                listOf(desktopText("countPrivacy", session.confirmed.size)) +
                    session.confirmed.map { desktopText("confirmedRecord", it.source.row, it.recording.describe()) } +
                    session.omitted.map { it.describe() },
                listOf(button("approveCounts", DiscoveryAction.ApproveCounts), saveDraftButton, reset),
            )
        }

        is DiscoveryState.Counting -> {
            DiscoveryView(
                desktopText("countProgress"),
                buttons = listOf(button("cancel", DiscoveryAction.CancelCounts)),
            )
        }

        is DiscoveryState.CountsFailed -> {
            failure.describe("ListenBrainz")
        }

        is DiscoveryState.NoSelections -> {
            DiscoveryView(desktopText("nothingSelected"), session.omitted.map { it.describe() }, listOf(reset))
        }

        is DiscoveryState.Preview -> {
            reportView()
        }

        is DraftScreen -> {
            toDraftView()
        }
    }

private fun DiscoveryState.Review.reviewView(): DiscoveryView =
    DiscoveryView(
        desktopText("review", session.completed + 1, session.input.tracks.size),
        listOf(track.describe(), desktopText("reviewHelp")),
        candidates.map { DiscoveryButton(it.describe(), DiscoveryAction.Select(request, it.id)) } +
            listOf(button("skip", DiscoveryAction.Skip(request)), saveDraftButton, reset),
    )

private fun DiscoveryState.Preview.reportView(): DiscoveryView =
    DiscoveryView(
        desktopText("preview"),
        listOf(desktopText("reportSummary", report.tracks.size, report.omitted.size, report.rejected.size)) +
            report.tracks.flatMap {
                listOf(it.describe(), desktopText("spotifyCatalogSourceMbid", it.confirmed.recording.id.value))
            } + report.omitted.map { it.describe() } + outcome.describe(),
        listOf(button("save", DiscoveryAction.Save), reset),
    )

private fun DiscoverySession.describeInput(): List<String> =
    listOf(desktopText("inputSummary", input.tracks.size, input.rejected.size)) +
        input.rejected.take(MAX_CATALOG_ROWS).map {
            val key =
                when (it.problem) {
                    CsvProblem.WrongColumnCount -> "wrongColumns"
                    CsvProblem.MissingTitleOrArtist -> "missingFields"
                }
            desktopText(key, it.row)
        } + input.duplicateCandidates.map { desktopText("duplicates", it.joinToString()) }

private fun InputProblem.describe(): String =
    when (this) {
        InputProblem.Read -> desktopText("inputRead")
        InputProblem.Empty -> desktopText("inputEmpty")
        InputProblem.TooMany -> desktopText("inputLimit", MAX_CATALOG_ROWS)
        is InputProblem.Malformed -> desktopText("malformed", row, details)
    }

private fun ReadFailure.describe(
    service: String,
    details: List<String> = emptyList(),
): DiscoveryView {
    val description =
        when (val result = problem) {
            PublicRead.Unavailable -> desktopText("providerUnavailable", service)
            PublicRead.InvalidResponse -> desktopText("providerInvalid", service)
            is PublicRead.Throttled -> desktopText("providerThrottle", service, result.retrySeconds)
        }
    return DiscoveryView(desktopText("readFailed"), listOf(description) + details, listOf(retry, reset))
}

private fun FileOutcome.describe(): List<String> =
    when (this) {
        FileOutcome.NoSelection -> emptyList()
        FileOutcome.Failed -> listOf(desktopText("saveFailed"))
        is FileOutcome.Saved -> listOf(desktopText("saved", path))
    }
