package music.discovery.persistence

import music.discovery.provider.spotify.AppendCheckpoint
import music.discovery.provider.spotify.AppendJob
import music.discovery.provider.spotify.AppendJobId
import music.discovery.provider.spotify.AppendJobRead
import music.discovery.provider.spotify.AppendJobStore
import music.discovery.provider.spotify.PendingAppend
import music.discovery.provider.spotify.SPOTIFY_APPEND_LIMIT
import music.discovery.recipeJson

internal class RoomAppendJobs(
    private val dao: SpotifyAppendDao,
) : AppendJobStore {
    override suspend fun insert(
        id: AppendJobId,
        checkpoint: AppendCheckpoint,
    ): Boolean {
        require(checkpoint.confirmed == 0 && checkpoint.pending == PendingAppend.None)
        val room =
            SpotifyAppendRow(
                id.value,
                checkpoint.target.account,
                checkpoint.target.playlist,
                0,
                recipeJson.encodeToString(checkpoint),
            )
        return dao.insert(room) != -1L
    }

    override suspend fun get(id: AppendJobId): AppendJobRead {
        val row = dao.get(id.value) ?: return AppendJobRead.Missing
        return row.toJob(id)
    }

    override suspend fun advance(
        from: AppendJob,
        to: AppendCheckpoint,
    ): Boolean {
        val target = from.checkpoint.target
        require(from.checkpoint.canAdvance(to))
        if (from.revision == Long.MAX_VALUE) return false
        val payload = recipeJson.encodeToString(to)
        return dao.advance(from.id.value, target.account, target.playlist, from.revision, payload) == 1
    }
}

private fun SpotifyAppendRow.toJob(id: AppendJobId): AppendJobRead =
    try {
        val saved = recipeJson.decodeFromString<AppendCheckpoint>(payload)
        if (saved.target.account == account && saved.target.playlist == playlist) {
            AppendJobRead.Found(AppendJob(id, revision, saved))
        } else {
            AppendJobRead.Invalid
        }
    } catch (_: IllegalArgumentException) {
        AppendJobRead.Invalid
    }

private fun AppendCheckpoint.canAdvance(next: AppendCheckpoint): Boolean {
    if (target != next.target || baseline != next.baseline || additions != next.additions) return false
    return when (val write = pending) {
        PendingAppend.None -> {
            val marked = next.pending
            val batch = minOf(additions.size - confirmed, SPOTIFY_APPEND_LIMIT)
            batch > 0 && marked == PendingAppend.InDoubt(batch) && next.confirmed == confirmed &&
                next.lastConfirmedVersion == lastConfirmedVersion
        }

        is PendingAppend.InDoubt -> {
            next.pending == PendingAppend.None && next.confirmed == confirmed + write.size &&
                next.lastConfirmedVersion != lastConfirmedVersion
        }
    }
}
