package music.discovery.desktop

import music.discovery.Pick
import music.discovery.Playlist
import music.discovery.Recording
import music.discovery.RecordingId
import music.discovery.Score
import music.discovery.provider.spotify.AccountAvailability
import music.discovery.provider.spotify.SpotifyCatalogCandidate
import music.discovery.provider.spotify.SpotifyCatalogSelection
import music.discovery.provider.spotify.SpotifyTrackUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SpotifyAwardDraftShelfTest {
    @Test
    fun keepsOnlyChosenMatchesInOriginalOrderAndRejectsStaleReferences() {
        val shelf = SpotifyAwardDraftShelf()
        val first = pick("11111111-0000-0000-0000-000000000000", "First")
        val second = pick("22222222-0000-0000-0000-000000000000", "Second")
        val third = pick("33333333-0000-0000-0000-000000000000", "Third")
        val source = Playlist("Reviewed playlist", listOf(first, second, third))
        shelf.stage(source)
        val draft = assertNotNull(shelf.state.value)
        val one = checked("0000000000000000000001")
        val three = checked("0000000000000000000003")
        assertEquals(3, draft.unresolved)
        assertTrue(shelf.remember(draft.tracks[2].ref, three))
        assertTrue(shelf.remember(draft.tracks[0].ref, one))
        val matched = assertNotNull(shelf.state.value)
        assertEquals(listOf(one.candidate.uri, three.candidate.uri), matched.additions)
        assertEquals(1, matched.unresolved)
        shelf.stage(source)
        assertEquals(matched, shelf.state.value)
        shelf.stage(source.copy(title = "New group"))
        assertFalse(shelf.remember(draft.tracks[0].ref, one))
        assertEquals(emptyList(), shelf.state.value?.additions)
    }
}

private fun pick(
    uuid: String,
    title: String,
): Pick {
    val track = Recording(RecordingId("musicbrainz", uuid), title, "Fixture artist", "Fixture album")
    return Pick(track, Score.Unscored, emptyList())
}

private fun checked(id: String): SpotifyCatalogSelection.Confirmed =
    SpotifyCatalogSelection.Confirmed(
        SpotifyCatalogCandidate(
            SpotifyTrackUri("spotify:track:$id"),
            "Fixture title",
            listOf("Fixture artist"),
            "Fixture album",
            AccountAvailability.Available,
        ),
    )
