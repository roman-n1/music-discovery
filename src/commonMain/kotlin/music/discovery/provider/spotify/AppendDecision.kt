package music.discovery.provider.spotify

internal sealed interface AppendDecision {
    data object MissingOrUnstableRead : AppendDecision

    data object DestinationChanged : AppendDecision

    data class ProviderBlocked(
        val reason: SpotifyProblem,
    ) : AppendDecision

    data object ContentsDiverged : AppendDecision

    data object AwaitingCommitEvidence : AppendDecision

    data object VerifiedComplete : AppendDecision

    data class PersistBeforePost(
        val checkpoint: AppendCheckpoint,
        val uris: List<SpotifyTrackUri>,
    ) : AppendDecision

    data class PersistConfirmed(
        val checkpoint: AppendCheckpoint,
    ) : AppendDecision
}

/** Pure safety decision. The caller must commit any checkpoint update before performing its associated I/O. */
internal fun decideAppend(
    checkpoint: AppendCheckpoint,
    result: PlaylistRead,
): AppendDecision =
    when (result) {
        PlaylistRead.WrongAccount -> {
            AppendDecision.DestinationChanged
        }

        is PlaylistRead.Blocked -> {
            AppendDecision.ProviderBlocked(result.reason)
        }

        PlaylistRead.Incomplete, PlaylistRead.ChangedDuringRead -> {
            AppendDecision.MissingOrUnstableRead
        }

        is PlaylistRead.Complete -> {
            if (result.target == checkpoint.target) checkpoint.reconcile(result) else AppendDecision.DestinationChanged
        }
    }

private fun AppendCheckpoint.reconcile(read: PlaylistRead.Complete): AppendDecision =
    when (val write = pending) {
        PendingAppend.None -> ready(read)
        is PendingAppend.InDoubt -> uncertain(read, write.size)
    }

private fun AppendCheckpoint.ready(read: PlaylistRead.Complete): AppendDecision =
    when {
        read.version != lastConfirmedVersion || read.items != expected(confirmed) -> {
            AppendDecision.ContentsDiverged
        }

        confirmed == additions.size -> {
            AppendDecision.VerifiedComplete
        }

        else -> {
            val batch = additions.drop(confirmed).take(SPOTIFY_APPEND_LIMIT)
            AppendDecision.PersistBeforePost(copy(pending = PendingAppend.InDoubt(batch.size)), batch)
        }
    }

private fun AppendCheckpoint.uncertain(
    read: PlaylistRead.Complete,
    size: Int,
): AppendDecision {
    val after = confirmed + size
    val sameVersion = read.version == lastConfirmedVersion
    val items = read.items
    return when {
        items == expected(after) && !sameVersion -> {
            AppendDecision.PersistConfirmed(
                copy(confirmed = after, pending = PendingAppend.None, lastConfirmedVersion = read.version),
            )
        }

        items == expected(confirmed) && sameVersion -> {
            AppendDecision.AwaitingCommitEvidence
        }

        else -> {
            AppendDecision.ContentsDiverged
        }
    }
}
