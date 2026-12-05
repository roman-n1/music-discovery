package music.discovery.provider.spotify

import music.discovery.provider.RetryHint

internal sealed interface SpotifyProblem {
    data object AuthenticationRequired : SpotifyProblem

    data object Forbidden : SpotifyProblem

    data object NotFound : SpotifyProblem

    data object InvalidResponse : SpotifyProblem

    data object Unavailable : SpotifyProblem

    data object QuotaExceeded : SpotifyProblem

    data object ReadBudgetExceeded : SpotifyProblem

    data class Throttled(
        val hint: RetryHint,
    ) : SpotifyProblem
}
