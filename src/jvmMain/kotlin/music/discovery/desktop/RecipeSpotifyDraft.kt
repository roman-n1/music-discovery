package music.discovery.desktop

import actron.core.Action
import actron.statechart.machine.ScreenStateBuilder
import music.discovery.Playlist

internal fun ScreenStateBuilder<EditorPhase, Action, Nothing>.spotifyDraftActions(shelf: SpotifyAwardDraftShelf?) {
    on<StageAwardGroup> {
        guard { shelf != null && (state as EditorPhase.Ready).content.spotifyGroup(it.index) != null }
        target {
            val content = (state as EditorPhase.Ready).content
            val playlist = requireNotNull(content.spotifyGroup(it.index))
            EditorPhase.Running(RecipeWork.StageSpotify(playlist), content)
        }
    }
}

private fun EditorContent.spotifyGroup(index: Int): Playlist? =
    (this as? EditorContent.AwardPreview)
        ?.takeIf { it.plan.hasOnlineEvidence() }
        ?.plan
        ?.playlists
        ?.getOrNull(index)

internal fun stageSpotify(
    shelf: SpotifyAwardDraftShelf?,
    playlist: Playlist,
    previous: EditorContent,
): EditorContent {
    shelf?.stage(playlist)
    return previous.preview().copy(spotifyDraftTitle = playlist.title)
}
