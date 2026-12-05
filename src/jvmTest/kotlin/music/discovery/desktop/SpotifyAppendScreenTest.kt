package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.provider.spotify.AppendCheckpoint
import music.discovery.provider.spotify.AppendInput
import music.discovery.provider.spotify.AppendPause
import music.discovery.provider.spotify.AppendPreview
import music.discovery.provider.spotify.BlockedReason
import music.discovery.provider.spotify.PlaylistTarget
import music.discovery.provider.spotify.SnapshotVersion
import music.discovery.provider.spotify.SpotifyExportStatus
import kotlin.test.Test
import kotlin.test.assertEquals

private const val PLAYLIST_ID = "1234567890123456789012"
private const val TRACK_URI = "spotify:track:0000000000000000000001"

class SpotifyAppendScreenTest {
    @Test
    fun explicitApprovalIsRequiredAndUsesTheReviewedProposal() =
        runTest {
            val actions = FakeSpotifyAppend()
            val store =
                MachineStore(
                    spotifyAppendMachine(actions, backgroundScope),
                    SpotifyAppendPage.Enter(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(ApproveAppend)
                assertEquals(0, actions.approvals.size)
                store.dispatchAndAwait(previewRequest(PLAYLIST_ID, TRACK_URI))
                store.state.first { it.context is SpotifyAppendPage.Review }
                assertEquals(0, actions.approvals.size)
                assertEquals(
                    PLAYLIST_ID,
                    actions.preview
                        ?.checkpoint
                        ?.target
                        ?.playlist,
                )
                store.dispatchAndAwait(ApproveAppend)
                store.state.first { it.context is SpotifyAppendPage.Finished }
                assertEquals(listOf(actions.preview), actions.approvals)
            } finally {
                store.close()
            }
        }

    @Test
    fun refreshIsExplicitAndUsesTheSameReviewedPlaylistAndAccount() =
        runTest {
            val actions = FakeSpotifyAppend(needsRefresh = true)
            val store =
                MachineStore(
                    spotifyAppendMachine(actions, backgroundScope),
                    SpotifyAppendPage.Enter(),
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(RefreshAuthorizedAppend)
                assertEquals(emptyList(), actions.refreshes)
                store.dispatchAndAwait(previewRequest(PLAYLIST_ID, TRACK_URI))
                store.state.first { it.context is SpotifyAppendPage.Review }
                store.dispatchAndAwait(ApproveAppend)
                store.state.first { (it.context as? SpotifyAppendPage.Finished)?.refreshTarget() != null }
                assertEquals(emptyList(), actions.refreshes)
                store.dispatchAndAwait(RefreshAuthorizedAppend)
                store.state.first {
                    val result = (it.context as? SpotifyAppendPage.Finished)?.result as? SpotifyAppendResult.Show
                    result?.status == SpotifyExportStatus.Verified(1)
                }
                val target = requireNotNull(actions.preview).checkpoint.target
                assertEquals(listOf(target), actions.refreshes)
            } finally {
                store.close()
            }
        }
}

private class FakeSpotifyAppend(
    private val needsRefresh: Boolean = false,
) : SpotifyAppendActions {
    var preview: AppendPreview.Proposed? = null
    val approvals = mutableListOf<AppendPreview.Proposed>()
    val refreshes = mutableListOf<PlaylistTarget>()

    override suspend fun preview(input: AppendInput): SpotifyAppendPreviewResult {
        val target = PlaylistTarget("fixture-account", input.playlistId)
        val plan = AppendCheckpoint(target, emptyList(), input.orderedTracks, SnapshotVersion("fixture-version"))
        val approved = AppendPreview.Proposed(plan, alreadyPresent = 0, duplicateRows = 0)
        preview = approved
        return SpotifyAppendPreviewResult.Show(approved)
    }

    override suspend fun approve(approved: AppendPreview.Proposed): SpotifyAppendResult {
        approvals += approved
        val status =
            if (needsRefresh) {
                SpotifyExportStatus.Paused(AppendPause.Blocked(BlockedReason.RefreshRequired))
            } else {
                SpotifyExportStatus.Verified(1)
            }
        return SpotifyAppendResult.Show(status, approved.checkpoint.target)
    }

    override suspend fun resume(playlistId: String): SpotifyAppendResult = error("No resume was authorized.")

    override suspend fun refreshAndResume(expected: PlaylistTarget): SpotifyAppendResult {
        refreshes += expected
        return SpotifyAppendResult.Show(SpotifyExportStatus.Verified(1), expected)
    }
}
