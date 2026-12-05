package music.discovery.provider.spotify

private const val MAX_PROPOSED_TRACKS = 12_000
private val playlistPattern = Regex("[A-Za-z0-9]{22}")

internal fun validPlaylistId(value: String): Boolean = playlistPattern.matches(value)

internal data class AppendInput(
    val playlistId: String,
    val orderedTracks: List<SpotifyTrackUri>,
) {
    init {
        require(playlistPattern.matches(playlistId))
        require(orderedTracks.size in 1..MAX_PROPOSED_TRACKS)
    }
}

internal sealed interface AppendInputResult {
    data class Valid(
        val input: AppendInput,
    ) : AppendInputResult

    data class InvalidTracks(
        val rows: List<Int>,
    ) : AppendInputResult

    data object InvalidPlaylist : AppendInputResult

    data object NothingToAppend : AppendInputResult

    data object TooManyTracks : AppendInputResult
}

internal fun parseAppendInput(
    playlistId: String,
    text: String,
): AppendInputResult {
    val playlist = playlistId.trim()
    if (!playlistPattern.matches(playlist)) return AppendInputResult.InvalidPlaylist
    return parseTracks(playlist, text)
}

private fun parseTracks(
    playlist: String,
    text: String,
): AppendInputResult {
    val tracks = mutableListOf<SpotifyTrackUri>()
    val invalid = mutableListOf<Int>()
    val indexed = text.lineSequence().mapIndexed { index, line -> (index + 1) to line.trim() }
    val input = indexed.filter { it.second.isNotEmpty() }
    for ((line, value) in input.take(MAX_PROPOSED_TRACKS + 1)) {
        try {
            tracks += SpotifyTrackUri(value)
        } catch (_: IllegalArgumentException) {
            invalid += line
        }
    }
    return when {
        tracks.size + invalid.size > MAX_PROPOSED_TRACKS -> AppendInputResult.TooManyTracks
        invalid.isNotEmpty() -> AppendInputResult.InvalidTracks(invalid)
        tracks.isEmpty() -> AppendInputResult.NothingToAppend
        else -> AppendInputResult.Valid(AppendInput(playlist, tracks))
    }
}

internal sealed interface AppendPreview {
    data class Proposed(
        val checkpoint: AppendCheckpoint,
        val alreadyPresent: Int,
        val duplicateRows: Int,
    ) : AppendPreview

    data class Unchanged(
        val alreadyPresent: Int,
        val duplicateRows: Int,
    ) : AppendPreview

    data class Blocked(
        val cause: SpotifyProblem,
    ) : AppendPreview

    data object UnstablePlaylist : AppendPreview

    data object WrongAccount : AppendPreview
}

/** Input from a private, stable Spotify read. This does not arm or write to the playlist. */
internal fun previewAppend(
    input: AppendInput,
    read: PlaylistRead,
): AppendPreview =
    when (read) {
        is PlaylistRead.Complete -> previewComplete(input, read)
        is PlaylistRead.Blocked -> AppendPreview.Blocked(read.reason)
        PlaylistRead.WrongAccount -> AppendPreview.WrongAccount
        PlaylistRead.Incomplete, PlaylistRead.ChangedDuringRead -> AppendPreview.UnstablePlaylist
    }

private fun previewComplete(
    input: AppendInput,
    read: PlaylistRead.Complete,
): AppendPreview {
    if (input.playlistId != read.target.playlist) return AppendPreview.UnstablePlaylist
    val distinct = input.orderedTracks.distinct()
    val existing = read.items.toSet()
    val missing = distinct.filterNot { it in existing }
    val already = distinct.size - missing.size
    val duplicates = input.orderedTracks.size - distinct.size
    return if (missing.isEmpty()) {
        AppendPreview.Unchanged(already, duplicates)
    } else {
        AppendPreview.Proposed(AppendCheckpoint(read.target, read.items, missing, read.version), already, duplicates)
    }
}
