package music.discovery.provider.spotify

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private val target = PlaylistTarget("synthetic-account", "synthetic-playlist")
private val baseline = listOf(track(900), track(900))
private val intended = (1..347).map(::track)
private val initialVersion = SnapshotVersion("v0")

class AppendRecoveryTest {
    @Test
    fun missingAcknowledgementIsReconciledWithoutPostingThatBatchAgain() {
        var job = AppendCheckpoint(target, baseline, intended, initialVersion)
        var remote = baseline
        var version = initialVersion
        val postSizes = mutableListOf<Int>()
        while (job.confirmed < intended.size) {
            val authorized = assertIs<AppendDecision.PersistBeforePost>(decideAppend(job, read(remote, version)))
            // Simulate durable storage before sending the request.
            job = restart(authorized.checkpoint)
            postSizes += authorized.uris.size
            if (postSizes.size == 2) {
                assertEquals(AppendDecision.AwaitingCommitEvidence, decideAppend(job, read(remote, version)))
            }
            // The server commits. Its second acknowledgement does not reach the caller.
            remote = remote + authorized.uris
            version = SnapshotVersion("v${postSizes.size}")
            val recovered = assertIs<AppendDecision.PersistConfirmed>(decideAppend(restart(job), read(remote, version)))
            job = restart(recovered.checkpoint)
        }
        assertEquals(listOf(100, 100, 100, 47), postSizes)
        assertEquals(baseline + intended, remote)
        assertEquals(AppendDecision.VerifiedComplete, decideAppend(job, read(remote, version)))
    }

    @Test
    fun partialContentConcurrentEditsAndAnotherAccountCannotAuthorizePost() {
        val original = AppendCheckpoint(target, baseline, intended, initialVersion)
        val armed = assertIs<AppendDecision.PersistBeforePost>(decideAppend(original, read(baseline)))
        val job = restart(armed.checkpoint)
        assertEquals(AppendDecision.AwaitingCommitEvidence, decideAppend(job, read(baseline)))
        assertEquals(AppendDecision.ContentsDiverged, decideAppend(job, read(baseline, SnapshotVersion("edited"))))
        assertEquals(AppendDecision.ContentsDiverged, decideAppend(job, read(baseline + armed.uris.take(3))))
        assertEquals(AppendDecision.ContentsDiverged, decideAppend(job, read(baseline + track(777))))
        val other = PlaylistRead.Complete(PlaylistTarget("other-account", target.playlist), initialVersion, baseline)
        assertEquals(AppendDecision.DestinationChanged, decideAppend(job, other))
    }

    @Test
    fun onlyAnExplicitEmptyPageProvesAnEmptyPlaylist() {
        val empty = listOf(PlaylistPage(0, 0, emptyList()))
        val verified = verifyPlaylistRead(target, "same", "same", empty)
        assertEquals(PlaylistRead.Complete(target, SnapshotVersion("same"), emptyList()), verified)
        val missing = verifyPlaylistRead(target, "same", "same", emptyList())
        assertEquals(PlaylistRead.Incomplete, missing)
    }

    @Test
    fun incompletePagesAndVersionChangesCannotAuthorizePost() {
        val existing = (1..120).map(::track)
        val job = AppendCheckpoint(target, existing, listOf(track(500)), initialVersion)
        val pages = pages(existing)
        val truncated = verifyPlaylistRead(target, "old", "old", pages.dropLast(1))
        assertEquals(PlaylistRead.Incomplete, truncated)
        assertEquals(AppendDecision.MissingOrUnstableRead, decideAppend(job, truncated))

        val changed = verifyPlaylistRead(target, "old", "new", pages)
        assertEquals(PlaylistRead.ChangedDuringRead, changed)
        assertEquals(AppendDecision.MissingOrUnstableRead, decideAppend(job, changed))
        assertEquals(PlaylistRead.Incomplete, verifyPlaylistRead(target, "old", "old", pages.reversed()))
    }
}

private fun track(index: Int): SpotifyTrackUri {
    val id = index.toString().padStart(22, '0')
    return SpotifyTrackUri("spotify:track:$id")
}

private fun restart(checkpoint: AppendCheckpoint): AppendCheckpoint {
    val wire = Json.encodeToString(checkpoint)
    return Json.decodeFromString(wire)
}

private fun pages(items: List<SpotifyTrackUri>): List<PlaylistPage> =
    items.chunked(SPOTIFY_PAGE_LIMIT).mapIndexed { index, page ->
        val offset = index * SPOTIFY_PAGE_LIMIT
        PlaylistPage(offset, items.size, page)
    }

private fun read(
    items: List<SpotifyTrackUri>,
    version: SnapshotVersion = initialVersion,
): PlaylistRead = verifyPlaylistRead(target, version.value, version.value, pages(items))
