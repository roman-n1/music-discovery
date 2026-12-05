package music.discovery.provider.spotify

private const val MAX_WORKER_STEPS = 400

internal sealed interface SpotifyExportStatus {
    data class Verified(
        val added: Int,
    ) : SpotifyExportStatus

    data class Paused(
        val reason: AppendPause,
    ) : SpotifyExportStatus

    data class Review(
        val decision: AppendDecision,
    ) : SpotifyExportStatus

    data object AlreadyRecorded : SpotifyExportStatus

    data object MissingJob : SpotifyExportStatus

    data object WorkerBusy : SpotifyExportStatus

    data object Unavailable : SpotifyExportStatus
}

/** Starts only from a user-approved preview. Resuming requires a separate, explicit caller action. */
internal class SpotifyAppendCoordinator(
    private val store: AppendJobStore,
    private val guard: AppendGuard,
    transport: AppendTransport,
) {
    private val worker = AppendWorker(store, transport, guard)

    suspend fun approveAndRun(preview: AppendPreview.Proposed): SpotifyExportStatus {
        val checkpoint = preview.checkpoint
        val id = checkpoint.target.jobId()
        // Room opens lazily; reading here initializes the database before taking its canonical file lock.
        return when (store.get(id)) {
            is AppendJobRead.Found -> SpotifyExportStatus.AlreadyRecorded
            AppendJobRead.Invalid -> SpotifyExportStatus.Unavailable
            AppendJobRead.Missing -> persistApproval(id, checkpoint)
        }
    }

    private suspend fun persistApproval(
        id: AppendJobId,
        checkpoint: AppendCheckpoint,
    ): SpotifyExportStatus {
        val persisted =
            guard.exclusively(ApprovalWrite.Unavailable, ApprovalWrite.Busy) {
                if (store.insert(id, checkpoint)) ApprovalWrite.Recorded else ApprovalWrite.Duplicate
            }
        return when (persisted) {
            ApprovalWrite.Recorded -> resume(checkpoint.target)
            ApprovalWrite.Duplicate -> SpotifyExportStatus.AlreadyRecorded
            ApprovalWrite.Busy -> SpotifyExportStatus.WorkerBusy
            ApprovalWrite.Unavailable -> SpotifyExportStatus.Unavailable
        }
    }

    suspend fun resume(target: PlaylistTarget): SpotifyExportStatus {
        val job = target.jobId()
        return when (store.get(job)) {
            AppendJobRead.Missing -> SpotifyExportStatus.MissingJob
            AppendJobRead.Invalid -> SpotifyExportStatus.Unavailable
            is AppendJobRead.Found -> runJob(job)
        }
    }

    /** Called only after a fresh grant for this exact target account is verified. */
    suspend fun resumeAfterRefresh(target: PlaylistTarget): SpotifyExportStatus {
        val id = target.jobId()
        return when (val result = worker.recordSuccessfulRefresh(id)) {
            AppendStep.RefreshRecorded -> runJob(id)
            else -> result.publicStatus()
        }
    }

    private suspend fun runJob(job: AppendJobId): SpotifyExportStatus {
        repeat(MAX_WORKER_STEPS) {
            val status = worker.step(job).runStatus(job)
            if (status is LoopStatus.Finished) return status.result
        }
        return SpotifyExportStatus.Unavailable
    }

    private suspend fun AppendStep.runStatus(job: AppendJobId): LoopStatus =
        when (this) {
            is AppendStep.AwaitingReadBack -> {
                LoopStatus.Continue
            }

            is AppendStep.Observed -> {
                when (val result = decision) {
                    AppendDecision.VerifiedComplete -> LoopStatus.Finished(verifiedCount(job))
                    is AppendDecision.PersistConfirmed -> LoopStatus.Continue
                    else -> LoopStatus.Finished(SpotifyExportStatus.Review(result))
                }
            }

            else -> {
                LoopStatus.Finished(publicStatus())
            }
        }

    private suspend fun verifiedCount(id: AppendJobId): SpotifyExportStatus =
        when (val saved = store.get(id)) {
            is AppendJobRead.Found -> SpotifyExportStatus.Verified(saved.job.checkpoint.confirmed)
            else -> SpotifyExportStatus.Unavailable
        }
}

private enum class ApprovalWrite { Recorded, Duplicate, Busy, Unavailable }

private sealed interface LoopStatus {
    data object Continue : LoopStatus

    data class Finished(
        val result: SpotifyExportStatus,
    ) : LoopStatus
}

private fun PlaylistTarget.jobId(): AppendJobId = AppendJobId("${account.length}:$account/$playlist")

private fun AppendStep.publicStatus(): SpotifyExportStatus =
    when (this) {
        AppendStep.MissingJob -> SpotifyExportStatus.MissingJob
        AppendStep.ChangedByAnotherWorker, AppendStep.LockedByAnotherWorker -> SpotifyExportStatus.WorkerBusy
        is AppendStep.Paused -> SpotifyExportStatus.Paused(reason)
        else -> SpotifyExportStatus.Unavailable
    }
