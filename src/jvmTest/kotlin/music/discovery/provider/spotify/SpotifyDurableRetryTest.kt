package music.discovery.provider.spotify

import kotlinx.coroutines.test.runTest
import music.discovery.persistence.openLibrary
import music.discovery.provider.RetryHint
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val destination = PlaylistTarget("fixture-account", "fixture-playlist")
private val single = SpotifyTrackUri("spotify:track:2222222222222222222221")
private val approval = AppendCheckpoint(destination, emptyList(), listOf(single), SnapshotVersion("before"))
private val job = AppendJobId("retry-fixture")
private const val FIRST_TIME = 1_000L
private const val NEXT_TIME = 3_000L

class SpotifyDurableRetryTest {
    @Test
    fun providerThrottlePersistsAndBlocksAnyPostUntilTheDeadlineAfterRestart() =
        runTest {
            usingJob { path ->
                val transport =
                    ScriptedRetry(
                        WriteReceipt.Rejected(SpotifyProblem.Throttled(RetryHint.Seconds(2))),
                        WriteReceipt.Acknowledged,
                    )
                var now = FIRST_TIME
                val pause = AppendStep.Paused(AppendPause.WaitUntil(NEXT_TIME))
                assertEquals(pause, runStep(path, transport, now))
                assertEquals(pause, runStep(path, transport, now))
                assertEquals(1, transport.posts)
                assertEquals(1, transport.reads)
                now = NEXT_TIME
                assertEquals(AppendStep.AwaitingReadBack(WriteReceipt.Acknowledged), runStep(path, transport, now))
                val decision = assertIs<AppendStep.Observed>(runStep(path, transport, now)).decision
                assertIs<AppendDecision.PersistConfirmed>(decision)
                assertEquals(AppendStep.Observed(AppendDecision.VerifiedComplete), runStep(path, transport, now))
                assertEquals(2, transport.posts)
            }
        }

    @Test
    fun aSecond401RequiresReauthorizationEvenAfterARecordedRefreshAndAReopen() =
        runTest {
            usingJob { path ->
                val rejected = WriteReceipt.Rejected(SpotifyProblem.AuthenticationRequired)
                val transport = ScriptedRetry(rejected, rejected)
                val refresh = AppendStep.Paused(AppendPause.Blocked(BlockedReason.RefreshRequired))
                assertEquals(refresh, runStep(path, transport, FIRST_TIME))
                assertEquals(refresh, runStep(path, transport, NEXT_TIME))
                openLibrary(path).use { library ->
                    val worker = AppendWorker(library.appendJobs, transport, library.appendGuard)
                    assertEquals(AppendStep.RefreshRecorded, worker.recordSuccessfulRefresh(job))
                    assertEquals(AppendStep.RefreshNotAllowed, worker.recordSuccessfulRefresh(job))
                }
                val login = AppendStep.Paused(AppendPause.Blocked(BlockedReason.ReauthorizationRequired))
                assertEquals(login, runStep(path, transport, NEXT_TIME))
                assertEquals(login, runStep(path, transport, NEXT_TIME))
                assertEquals(2, transport.posts)
            }
        }

    @Test
    fun quotaDoesNotBecomeATimerAndReadThrottleDoesNotEraseUncertainWrite() =
        runTest {
            usingJob { path ->
                val transport = ScriptedRetry(WriteReceipt.Uncertain)
                assertEquals(AppendStep.AwaitingReadBack(WriteReceipt.Uncertain), runStep(path, transport, FIRST_TIME))
                transport.blockedRead = PlaylistRead.Blocked(SpotifyProblem.QuotaExceeded)
                val quota = AppendStep.Paused(AppendPause.Blocked(BlockedReason.Quota))
                assertEquals(quota, runStep(path, transport, NEXT_TIME))
                assertEquals(quota, runStep(path, transport, Long.MAX_VALUE))
                openLibrary(path).use { library ->
                    val actual = assertIs<AppendJobRead.Found>(library.appendJobs.get(job))
                    assertEquals(PendingAppend.InDoubt(1), actual.job.checkpoint.pending)
                }
                assertEquals(1, transport.posts)
                assertEquals(2, transport.reads)
            }
        }
}

private suspend fun runStep(
    path: Path,
    transport: AppendTransport,
    epoch: Long,
): AppendStep =
    openLibrary(path).use { library ->
        AppendWorker(library.appendJobs, transport, library.appendGuard) { epoch }.step(job)
    }

private class ScriptedRetry(
    vararg attempts: WriteReceipt,
) : AppendTransport {
    private val attempts = ArrayDeque(attempts.toList())
    private var contents = PlaylistRead.Complete(destination, approval.lastConfirmedVersion, emptyList())
    var blockedRead: PlaylistRead = contents
    var posts = 0
        private set
    var reads = 0
        private set

    override suspend fun read(target: PlaylistTarget): PlaylistRead {
        reads++
        val scripted = blockedRead
        return if (scripted is PlaylistRead.Blocked) scripted else contents
    }

    override suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt {
        posts++
        val reply = attempts.removeFirst()
        if (reply == WriteReceipt.Acknowledged) {
            contents = PlaylistRead.Complete(destination, SnapshotVersion("after"), items)
        }
        return reply
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun usingJob(work: suspend (Path) -> Unit) {
    val dir = createTempDirectory()
    val path = dir.resolve("retry.sqlite")
    try {
        openLibrary(path).use { assertTrue(it.appendJobs.insert(job, approval)) }
        work(path)
    } finally {
        dir.deleteRecursively()
    }
}
