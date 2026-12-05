package music.discovery.provider.spotify

import kotlinx.serialization.Serializable
import music.discovery.provider.RetryHint

private const val MILLIS_PER_SECOND = 1_000L
private const val FALLBACK_THROTTLE_SECONDS = 60L
private const val READ_BACKOFF_SECONDS = 5L

@Serializable
internal sealed interface AppendPause {
    @Serializable
    data object None : AppendPause

    @Serializable
    data class WaitUntil(
        val epochMillis: Long,
    ) : AppendPause {
        init {
            require(epochMillis >= 0)
        }
    }

    @Serializable
    data class Blocked(
        val reason: BlockedReason,
    ) : AppendPause
}

@Serializable
internal enum class BlockedReason {
    RefreshRequired,
    ReauthorizationRequired,
    Permission,
    Quota,
    MissingTarget,
    InvalidResponse,
}

@Serializable
internal enum class RefreshBudget { Available, Exhausted }

internal fun SpotifyProblem.pause(
    now: Long,
    budget: RefreshBudget,
): AppendPause =
    when (this) {
        SpotifyProblem.AuthenticationRequired -> {
            val reason =
                when (budget) {
                    RefreshBudget.Available -> BlockedReason.RefreshRequired
                    RefreshBudget.Exhausted -> BlockedReason.ReauthorizationRequired
                }
            AppendPause.Blocked(reason)
        }

        SpotifyProblem.Forbidden -> {
            AppendPause.Blocked(BlockedReason.Permission)
        }

        SpotifyProblem.QuotaExceeded -> {
            AppendPause.Blocked(BlockedReason.Quota)
        }

        SpotifyProblem.NotFound -> {
            AppendPause.Blocked(BlockedReason.MissingTarget)
        }

        SpotifyProblem.InvalidResponse, SpotifyProblem.ReadBudgetExceeded -> {
            AppendPause.Blocked(BlockedReason.InvalidResponse)
        }

        SpotifyProblem.Unavailable -> {
            AppendPause.WaitUntil(now.afterSeconds(READ_BACKOFF_SECONDS))
        }

        is SpotifyProblem.Throttled -> {
            AppendPause.WaitUntil(now.afterSeconds(hint.delaySeconds()))
        }
    }

private fun RetryHint.delaySeconds(): Long =
    when (this) {
        is RetryHint.Seconds -> value
        RetryHint.Unspecified -> FALLBACK_THROTTLE_SECONDS
    }

private fun Long.afterSeconds(seconds: Long): Long {
    val epoch = coerceAtLeast(0)
    val limit = (Long.MAX_VALUE - epoch) / MILLIS_PER_SECOND
    val delay = seconds.coerceAtLeast(0)
    return if (delay > limit) Long.MAX_VALUE else epoch + delay * MILLIS_PER_SECOND
}
