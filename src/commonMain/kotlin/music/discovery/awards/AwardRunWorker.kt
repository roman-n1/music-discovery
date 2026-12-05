package music.discovery.awards

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import music.discovery.PlaylistPlan

internal sealed interface AwardRunResult {
    data class Ready(
        val plan: PlaylistPlan,
    ) : AwardRunResult

    data object MissingConnection : AwardRunResult

    data object LockedConnection : AwardRunResult

    data object Unavailable : AwardRunResult

    data object NoSavedInput : AwardRunResult

    data object Busy : AwardRunResult

    data object Cancelled : AwardRunResult
}

internal fun interface AwardPlanProvider {
    suspend fun generate(input: AwardRunInput): AwardRunResult
}

/** Callers await work in the app-owned scope; leaving a screen does not cancel or duplicate it. */
internal class AwardRunWorker(
    private val appScope: CoroutineScope,
    private val journal: AwardRunJournal,
    private val provider: AwardPlanProvider,
) {
    private val lock = Mutex()
    private var active: Attempt = Attempt.None

    suspend fun start(input: AwardRunInput): AwardRunResult {
        val attempt =
            lock.withLock {
                if (active.isRunning()) {
                    Start.Blocked(AwardRunResult.Busy)
                } else {
                    begin(input)
                }
            }
        return attempt.await()
    }

    suspend fun previousInput(): AwardInputRead = journal.previous()

    /** Requires a fresh user action. Merely reading the journal never starts network work. */
    suspend fun resume(): AwardRunResult {
        val attempt =
            lock.withLock {
                when (val current = active) {
                    is Attempt.Work -> if (!current.job.isCompleted) Start.Accepted(current.job) else resumeFromStore()
                    Attempt.None -> resumeFromStore()
                }
            }
        return attempt.await()
    }

    suspend fun cancel() {
        lock.withLock {
            val current = active
            if (current is Attempt.Work) current.job.cancel()
        }
    }

    private suspend fun resumeFromStore(): Start =
        when (val input = journal.previous()) {
            AwardInputRead.Missing -> Start.Blocked(AwardRunResult.NoSavedInput)
            AwardInputRead.Unavailable -> Start.Blocked(AwardRunResult.Unavailable)
            is AwardInputRead.Found -> begin(input.input)
        }

    private suspend fun begin(input: AwardRunInput): Start =
        when (journal.remember(input)) {
            AwardInputWrite.Unavailable -> {
                Start.Blocked(AwardRunResult.Unavailable)
            }

            AwardInputWrite.Saved -> {
                val work = appScope.async { provider.generate(input) }
                active = Attempt.Work(work)
                Start.Accepted(work)
            }
        }
}

private sealed interface Attempt {
    data object None : Attempt

    data class Work(
        val job: Deferred<AwardRunResult>,
    ) : Attempt
}

private sealed interface Start {
    data class Accepted(
        val job: Deferred<AwardRunResult>,
    ) : Start

    data class Blocked(
        val reason: AwardRunResult,
    ) : Start
}

private fun Attempt.isRunning(): Boolean = this is Attempt.Work && !job.isCompleted

private suspend fun Start.await(): AwardRunResult =
    when (this) {
        is Start.Blocked -> {
            reason
        }

        is Start.Accepted -> {
            try {
                job.await()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                AwardRunResult.Cancelled
            }
        }
    }
