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
    suspend fun <T> exclusively(
        unavailable: T,
        busy: T,
        work: suspend () -> T,
    ): T
}

internal sealed interface AppendStep {
    data object MissingJob : AppendStep

    data object InvalidJob : AppendStep

    data object ChangedByAnotherWorker : AppendStep

    data object LockedByAnotherWorker : AppendStep

    data object LockUnavailable : AppendStep

    data class Paused(
        val reason: AppendPause,
    ) : AppendStep

    data object RefreshNotAllowed : AppendStep

    data object RefreshRecorded : AppendStep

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
    private val epochMillis: () -> Long = {
        kotlin.time.Clock.System
            .now()
            .toEpochMilliseconds()
    },
) {
    suspend fun step(id: AppendJobId): AppendStep =
        guard.exclusively(AppendStep.LockUnavailable, AppendStep.LockedByAnotherWorker) {
            when (val stored = jobs.get(id)) {
                AppendJobRead.Missing -> AppendStep.MissingJob
                AppendJobRead.Invalid -> AppendStep.InvalidJob
                is AppendJobRead.Found -> work(stored.job)
            }
        }

    /** The caller has successfully obtained a refreshed token for this job, not merely requested one. */
    suspend fun recordSuccessfulRefresh(id: AppendJobId): AppendStep =
        guard.exclusively(AppendStep.LockUnavailable, AppendStep.LockedByAnotherWorker) {
            when (val stored = jobs.get(id)) {
                AppendJobRead.Missing -> AppendStep.MissingJob
                AppendJobRead.Invalid -> AppendStep.InvalidJob
                is AppendJobRead.Found -> recordRefresh(stored.job)
            }
        }

    private suspend fun recordRefresh(job: AppendJob): AppendStep {
        val checkpoint = job.checkpoint
        val awaiting = AppendPause.Blocked(BlockedReason.RefreshRequired)
        if (checkpoint.pause != awaiting || checkpoint.refreshBudget != RefreshBudget.Available) {
            return AppendStep.RefreshNotAllowed
        }
        val updated = checkpoint.copy(pause = AppendPause.None, refreshBudget = RefreshBudget.Exhausted)
        return persist(job, updated, AppendStep.RefreshRecorded)
    }

    private suspend fun work(job: AppendJob): AppendStep {
        val checkpoint = job.checkpoint
        val pause = checkpoint.pause
        if (pause is AppendPause.Blocked || (pause is AppendPause.WaitUntil && epochMillis() < pause.epochMillis)) {
            return AppendStep.Paused(pause)
        }
        val active = checkpoint.copy(pause = AppendPause.None)
        val decision = decideAppend(active, transport.read(active.target))
        return when (decision) {
            is AppendDecision.PersistBeforePost -> send(job, decision)
            is AppendDecision.PersistConfirmed -> persist(job, decision.checkpoint, AppendStep.Observed(decision))
            is AppendDecision.ProviderBlocked -> pause(job, decision.reason, job.checkpoint.pending)
            else -> AppendStep.Observed(decision)
        }
    }

    private suspend fun pause(
        job: AppendJob,
        reason: SpotifyProblem,
        pending: PendingAppend,
    ): AppendStep {
        val pause = reason.pause(epochMillis(), job.checkpoint.refreshBudget)
        val updated = job.checkpoint.copy(pending = pending, pause = pause)
        return persist(job, updated, AppendStep.Paused(pause))
    }

    private suspend fun persist(
        job: AppendJob,
        next: AppendCheckpoint,
        whenSaved: AppendStep,
    ): AppendStep = if (jobs.advance(job, next)) whenSaved else AppendStep.ChangedByAnotherWorker

    private suspend fun send(
        job: AppendJob,
        decision: AppendDecision.PersistBeforePost,
    ): AppendStep {
        currentCoroutineContext().ensureActive()
        if (!jobs.advance(job, decision.checkpoint)) return AppendStep.ChangedByAnotherWorker
        currentCoroutineContext().ensureActive()
        val receipt = transport.post(job.checkpoint.target, decision.uris)
        return if (receipt is WriteReceipt.Rejected) {
            val armed = AppendJob(job.id, job.revision + 1, decision.checkpoint)
            pause(armed, receipt.reason, PendingAppend.None)
        } else {
            AppendStep.AwaitingReadBack(receipt)
        }
    }
}
