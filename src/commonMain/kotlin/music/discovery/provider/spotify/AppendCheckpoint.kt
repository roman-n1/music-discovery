package music.discovery.provider.spotify

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

internal const val SPOTIFY_APPEND_LIMIT = 100
internal const val SPOTIFY_PAGE_LIMIT = 50

@Serializable
@JvmInline
internal value class SpotifyTrackUri(
    val value: String,
) {
    init {
        require(uriPattern.matches(value))
    }
}

private val uriPattern = Regex("spotify:track:[A-Za-z0-9]{22}")

@Serializable
internal data class PlaylistTarget(
    val account: String,
    val playlist: String,
) {
    init {
        require(account.isNotBlank() && playlist.isNotBlank())
    }
}

@Serializable
@JvmInline
internal value class SnapshotVersion(
    val value: String,
) {
    init {
        require(value.isNotBlank())
    }
}

@Serializable
internal sealed interface PendingAppend {
    @Serializable
    data object None : PendingAppend

    @Serializable
    data class InDoubt(
        val size: Int,
    ) : PendingAppend {
        init {
            require(size in 1..SPOTIFY_APPEND_LIMIT)
        }
    }
}

/** Represents an approved append, not an authorization token. No secret can enter this record. */
@Serializable
internal data class AppendCheckpoint(
    val target: PlaylistTarget,
    val baseline: List<SpotifyTrackUri>,
    val additions: List<SpotifyTrackUri>,
    val lastConfirmedVersion: SnapshotVersion,
    val confirmed: Int = 0,
    val pending: PendingAppend = PendingAppend.None,
    val pause: AppendPause = AppendPause.None,
    val refreshBudget: RefreshBudget = RefreshBudget.Available,
) {
    init {
        require(confirmed in 0..additions.size)
        require(additions.distinct().size == additions.size)
        val previous = baseline.toSet()
        require(additions.none { it in previous })
        val write = pending
        if (write is PendingAppend.InDoubt) require(write.size <= additions.size - confirmed)
    }

    fun expected(through: Int): List<SpotifyTrackUri> = baseline + additions.take(through)
}
