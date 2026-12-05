package music.discovery.provider.spotify

import kotlinx.coroutines.test.runTest
import music.discovery.persistence.openLibrary
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val PRIVATE_PLAYLIST = "2222222222222222222222"
private val oldTrack = SpotifyTrackUri("spotify:track:0000000000000000000031")
private val newTrack = SpotifyTrackUri("spotify:track:0000000000000000000032")
private val account = PlaylistTarget("fixture-stable", PRIVATE_PLAYLIST)

class SpotifyAppendCoordinatorTest {
    @OptIn(ExperimentalPathApi::class)
    @Test
    fun previewWithoutApprovalDoesNotCreateAJobAndApprovedAppendPreservesExistingItems() =
        runTest {
            val directory = createTempDirectory()
            try {
                openLibrary(directory.resolve("spotify.sqlite")).use { library ->
                    val transport = FixtureAppendTransport()
                    val coordinator = SpotifyAppendCoordinator(library.appendJobs, library.appendGuard, transport)
                    val input = AppendInput(PRIVATE_PLAYLIST, listOf(oldTrack, newTrack, newTrack))
                    val preview = assertIs<AppendPreview.Proposed>(previewAppend(input, transport.read(account)))
                    assertEquals(0, transport.posts)
                    assertEquals(SpotifyExportStatus.MissingJob, coordinator.resume(account))
                    assertEquals(0, transport.posts)
                    assertEquals(SpotifyExportStatus.Verified(1), coordinator.approveAndRun(preview))
                    assertEquals(1, transport.posts)
                    assertEquals(listOf(oldTrack, oldTrack, newTrack), transport.items)
                    assertEquals(SpotifyExportStatus.AlreadyRecorded, coordinator.approveAndRun(preview))
                    assertEquals(1, transport.posts)
                }
            } finally {
                directory.deleteRecursively()
            }
        }
}

private class FixtureAppendTransport : AppendTransport {
    var items = listOf(oldTrack, oldTrack)
        private set
    var posts = 0
        private set

    override suspend fun read(target: PlaylistTarget): PlaylistRead =
        PlaylistRead.Complete(target, SnapshotVersion("fixture-$posts"), items)

    override suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt {
        posts++
        this.items += items
        return WriteReceipt.Acknowledged
    }
}
