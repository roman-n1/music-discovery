package music.discovery.desktop

import music.discovery.Observation
import music.discovery.ObservationSource
import music.discovery.Outcome
import music.discovery.Recording
import music.discovery.provider.recordingMbidOrNull

private const val MAX_TRACK_PREVIEW = 80
private const val MAX_ISSUE_PREVIEW = 10

internal fun awardConsentView(request: AwardRequest): RecipeEditorView.Message {
    val key =
        when (request) {
            is AwardRequest.New -> "awardConsent"
            AwardRequest.Resume -> "awardConsentResume"
        }
    return RecipeEditorView.Message(
        desktopText(key),
        listOf(
            RecipeControl(desktopText("awardApprove"), AwardAction.Approve),
            RecipeControl(desktopText("awardBack"), AwardAction.Back),
        ),
    )
}

internal fun inProgressView(work: RecipeWork): RecipeEditorView.Message =
    when (work) {
        is RecipeWork.Award -> {
            RecipeEditorView.Message(
                desktopText("awardWorking"),
                listOf(RecipeControl(desktopText("awardCancel"), AwardAction.Cancel)),
            )
        }

        else -> {
            RecipeEditorView.Message(desktopText("recipeWorking"))
        }
    }

internal fun awardPreviewView(
    content: EditorContent.AwardPreview,
    canStageSpotify: Boolean = false,
): RecipeEditorView.Overview {
    val plan = content.plan
    val groups = plan.playlists.map { desktopText("awardPlaylist", it.title, it.tracks.size) }
    val trackLines =
        plan.playlists.flatMap { it.tracks }.take(MAX_TRACK_PREVIEW).flatMap { pick ->
            val sources =
                pick.evidence
                    .flatMap { it.observations }
                    .distinct()
                    .map(Observation::attribution)
            val track = desktopText("awardTrack", pick.recording.title, pick.recording.artist, sources.joinToString())
            listOfNotNull(track, pick.recording.musicBrainzIdLabel())
        }
    val issues =
        plan.decisions
            .filter { it.outcome == Outcome.UNRESOLVED }
            .take(MAX_ISSUE_PREVIEW)
            .map { it.reason }
    val note =
        when {
            !plan.hasOnlineEvidence() -> listOf(desktopText("awardNoEvidence"))
            plan.partial -> listOf(desktopText("awardPartial"))
            else -> emptyList()
        }
    val staged = content.spotifyDraftTitle?.let { desktopText("spotifyDraftStaged", it) }
    val lines = note + groups + trackLines + issues + content.export.description() + listOfNotNull(staged)
    val buttons =
        buildList {
            when {
                content.exportable(partial = true) -> {
                    add(RecipeControl(desktopText("awardZipPartial"), AwardAction.SavePartial))
                }

                content.exportable(partial = false) -> {
                    add(RecipeControl(desktopText("awardZip"), AwardAction.Save))
                }
            }
            if (canStageSpotify && plan.hasOnlineEvidence()) {
                plan.playlists.forEachIndexed { index, playlist ->
                    add(RecipeControl(desktopText("spotifyDraftStage", playlist.title), StageAwardGroup(index)))
                }
            }
            add(RecipeControl(desktopText("awardBack"), AwardAction.Back))
        }
    return RecipeEditorView.Overview(plan.summary(), lines, buttons)
}

private fun Observation.attribution(): String =
    when (val attribution = source) {
        ObservationSource.Undeclared -> desktopText("awardCountWithoutLink", metric.provider, value)
        is ObservationSource.ProviderLink -> desktopText("awardCountWithLink", metric.provider, value, attribution.url)
    }

private fun FileOutcome.description(): List<String> =
    when (this) {
        FileOutcome.NoSelection -> emptyList()
        FileOutcome.Failed -> listOf(desktopText("saveFailed"))
        is FileOutcome.Saved -> listOf(desktopText("saved", path))
    }

internal fun awardNoticeText(notice: AwardNotice): String =
    desktopText(
        when (notice) {
            AwardNotice.MissingConnection -> "awardMissingConnection"
            AwardNotice.Locked -> "awardLocked"
            AwardNotice.Unavailable -> "awardUnavailable"
            AwardNotice.NoSavedInput -> "awardNoSavedInput"
            AwardNotice.Busy -> "awardBusy"
            AwardNotice.Cancelled -> "awardCancelled"
        },
    )

private fun Recording.musicBrainzIdLabel(): String? =
    id.value
        .takeIf { id.namespace == "musicbrainz" }
        ?.let(::recordingMbidOrNull)
        ?.let { desktopText("spotifyCatalogSourceMbid", it.value) }
