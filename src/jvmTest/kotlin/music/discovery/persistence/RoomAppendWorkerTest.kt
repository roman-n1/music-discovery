package music.discovery.persistence

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import music.discovery.provider.spotify.AppendCheckpoint
import music.discovery.provider.spotify.AppendDecision
import music.discovery.provider.spotify.AppendJobId
import music.discovery.provider.spotify.AppendJobRead
import music.discovery.provider.spotify.AppendStep
import music.discovery.provider.spotify.AppendTransport
import music.discovery.provider.spotify.AppendWorker
import music.discovery.provider.spotify.PendingAppend
import music.discovery.provider.spotify.PlaylistRead
import music.discovery.provider.spotify.PlaylistTarget
import music.discovery.provider.spotify.SnapshotVersion
import music.discovery.provider.spotify.SpotifyTrackUri
import music.discovery.provider.spotify.WriteReceipt
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val job = AppendJobId("fixture-job")
private val destination = PlaylistTarget("fixture-account", "fixture-playlist")
private val baseline = SnapshotVersion("initial")
private val track = SpotifyTrackUri("spotify:track:0000000000000000000001")
private val approved = AppendCheckpoint(destination, emptyList(), listOf(track), baseline)

class RoomAppendWorkerTest {
    @Test
    fun restartReconcilesALateCommitWithoutAnotherPost() =
        runTest {
            withDatabase { path ->
                val fake = FakePlaylist()
                openLibrary(path).use { first ->
                    assertTrue(first.appendJobs.insert(job, approved))
                    assertFalse(first.appendJobs.insert(AppendJobId("second"), approved))
                    val worker = AppendWorker(first.appendJobs, fake, first.appendGuard)
                    assertEquals(AppendStep.AwaitingReadBack(WriteReceipt.Uncertain), worker.step(job))
                    val saved = assertIs<AppendJobRead.Found>(first.appendJobs.get(job)).job
                    assertEquals(PendingAppend.InDoubt(1), saved.checkpoint.pending)
                }

                openLibrary(path).use { reopened ->
                    val worker = AppendWorker(reopened.appendJobs, fake, reopened.appendGuard)
                    assertEquals(AppendStep.Observed(AppendDecision.AwaitingCommitEvidence), worker.step(job))
                    fake.commitLate()
                    assertIs<AppendDecision.PersistConfirmed>(assertIs<AppendStep.Observed>(worker.step(job)).decision)
                    assertEquals(AppendStep.Observed(AppendDecision.VerifiedComplete), worker.step(job))
                    assertEquals(1, fake.posts)
                }
            }
        }

    @Test
    fun obsoleteRevisionCannotReplaceAnArmedBatch() =
        runTest {
            withDatabase { path ->
                openLibrary(path).use { store ->
                    assertTrue(store.appendJobs.insert(job, approved))
                    val original = assertIs<AppendJobRead.Found>(store.appendJobs.get(job)).job
                    val armed = approved.copy(pending = PendingAppend.InDoubt(1))
                    assertTrue(store.appendJobs.advance(original, armed))
                    assertFalse(store.appendJobs.advance(original, armed))
                    val latest = assertIs<AppendJobRead.Found>(store.appendJobs.get(job)).job
                    assertEquals(1L, latest.revision)
                    assertEquals(armed, latest.checkpoint)
                }
            }
        }

    @Test
    fun secondDatabaseHandleCannotReadOrWriteWhilePostIsInProgress() =
        runTest {
            withDatabase { path ->
                openLibrary(path).use { first ->
                    openLibrary(path).use { second ->
                        assertTrue(first.appendJobs.insert(job, approved))
                        val fake = BlockingPlaylist()
                        val firstWorker = AppendWorker(first.appendJobs, fake, first.appendGuard)
                        val secondWorker = AppendWorker(second.appendJobs, fake, second.appendGuard)
                        val running = async { firstWorker.step(job) }
                        fake.started.await()
                        val saved = assertIs<AppendJobRead.Found>(second.appendJobs.get(job)).job
                        assertEquals(PendingAppend.InDoubt(1), saved.checkpoint.pending)
                        assertEquals(AppendStep.LockedByAnotherWorker, secondWorker.step(job))
                        fake.allowReturn.complete(Unit)
                        assertEquals(AppendStep.AwaitingReadBack(WriteReceipt.Uncertain), running.await())
                        assertEquals(1, fake.reads)
                    }
                }
            }
        }
}

private class FakePlaylist : AppendTransport {
    private var version = baseline
    private var items = emptyList<SpotifyTrackUri>()
    var posts: Int = 0
        private set

    override suspend fun read(target: PlaylistTarget): PlaylistRead = PlaylistRead.Complete(target, version, items)

    override suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt {
        assertEquals(listOf(track), items)
        posts++
        return WriteReceipt.Uncertain
    }

    fun commitLate() {
        version = SnapshotVersion("written")
        items = listOf(track)
    }
}

private class BlockingPlaylist : AppendTransport {
    val started = CompletableDeferred<Unit>()
    val allowReturn = CompletableDeferred<Unit>()
    var reads: Int = 0
        private set

    override suspend fun read(target: PlaylistTarget): PlaylistRead {
        reads++
        return PlaylistRead.Complete(target, baseline, emptyList())
    }

    override suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt {
        started.complete(Unit)
        allowReturn.await()
        return WriteReceipt.Uncertain
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withDatabase(work: suspend (Path) -> Unit) {
    val directory = createTempDirectory()
    try {
        work(directory.resolve("library.sqlite"))
    } finally {
        directory.deleteRecursively()
    }
}
