package music.discovery.provider.spotify

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface WriteReceipt {
    data object Acknowledged : WriteReceipt

    data object Uncertain : WriteReceipt

    data class Rejected(
        val reason: SpotifyProblem,
    ) : WriteReceipt
}

internal interface AppendTransport {
    suspend fun read(target: PlaylistTarget): PlaylistRead

    suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt
}

/** Guards the entire read–persist–send interval, including across desktop processes. */
internal interface AppendGuard {
    suspend fun exclusively(work: suspend () -> AppendStep): AppendStep
}

internal sealed interface AppendStep {
    data object MissingJob : AppendStep

    data object InvalidJob : AppendStep

    data object ChangedByAnotherWorker : AppendStep

    data object LockedByAnotherWorker : AppendStep

    data object LockUnavailable : AppendStep

    data class Observed(
        val decision: AppendDecision,
    ) : AppendStep

    data class AwaitingReadBack(
        val receipt: WriteReceipt,
    ) : AppendStep
}

/** A worker step owns no retry loop, never creates a playlist and never deletes items. */
internal class AppendWorker(
    private val jobs: AppendJobStore,
    private val transport: AppendTransport,
    private val guard: AppendGuard,
) {
    suspend fun step(id: AppendJobId): AppendStep =
        guard.exclusively {
            when (val stored = jobs.get(id)) {
                AppendJobRead.Missing -> AppendStep.MissingJob
                AppendJobRead.Invalid -> AppendStep.InvalidJob
                is AppendJobRead.Found -> work(stored.job)
            }
        }

    private suspend fun work(job: AppendJob): AppendStep {
        val target = job.checkpoint.target
        val decision = decideAppend(job.checkpoint, transport.read(target))
        return when (decision) {
            is AppendDecision.PersistBeforePost -> {
                send(job, decision)
            }

            is AppendDecision.PersistConfirmed -> {
                if (jobs.advance(job, decision.checkpoint)) {
                    AppendStep.Observed(decision)
                } else {
                    AppendStep.ChangedByAnotherWorker
                }
            }

            else -> {
                AppendStep.Observed(decision)
            }
        }
    }

    private suspend fun send(
        job: AppendJob,
        decision: AppendDecision.PersistBeforePost,
    ): AppendStep {
        currentCoroutineContext().ensureActive()
        if (!jobs.advance(job, decision.checkpoint)) return AppendStep.ChangedByAnotherWorker
        currentCoroutineContext().ensureActive()
        val receipt = transport.post(job.checkpoint.target, decision.uris)
        return AppendStep.AwaitingReadBack(receipt)
    }
}
