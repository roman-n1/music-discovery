package music.discovery.provider.spotify

internal data class PlaylistPage(
    val offset: Int,
    val total: Int,
    val items: List<SpotifyTrackUri>,
)

internal sealed interface PlaylistRead {
    data class Complete(
        val target: PlaylistTarget,
        val version: SnapshotVersion,
        val items: List<SpotifyTrackUri>,
    ) : PlaylistRead

    data class Blocked(
        val reason: SpotifyProblem,
    ) : PlaylistRead

    data object WrongAccount : PlaylistRead

    data object Incomplete : PlaylistRead

    data object ChangedDuringRead : PlaylistRead
}

internal fun verifyPlaylistRead(
    target: PlaylistTarget,
    versionBefore: String,
    versionAfter: String,
    pages: List<PlaylistPage>,
): PlaylistRead =
    when {
        versionBefore.isBlank() || versionAfter.isBlank() -> PlaylistRead.Incomplete
        versionBefore != versionAfter -> PlaylistRead.ChangedDuringRead
        !pages.isComplete() -> PlaylistRead.Incomplete
        else -> PlaylistRead.Complete(target, SnapshotVersion(versionAfter), pages.flatMap { it.items })
    }

private fun List<PlaylistPage>.isComplete(): Boolean {
    val initial = firstOrNull() ?: return false
    return if (initial.total == 0) {
        singleOrNull() == PlaylistPage(0, 0, emptyList())
    } else {
        hasAllItems(initial.total)
    }
}

private fun List<PlaylistPage>.hasAllItems(total: Int): Boolean {
    var offset = 0
    for (page in this) {
        val size = page.items.size
        val consistent = page.offset == offset && page.total == total
        if (!consistent || size !in 1..SPOTIFY_PAGE_LIMIT || size > total - offset) return false
        offset += size
    }
    return offset == total
}
