package music.discovery.provider.spotify

import io.ktor.client.engine.HttpClientEngine
import music.discovery.credential.CredentialMaterial

private val playlistIdPattern = Regex("[A-Za-z0-9]{22}")
private const val MAX_READ_PAGES = 250

internal class SpotifyHttpTransport(
    engine: HttpClientEngine,
    token: CredentialMaterial,
) : AppendTransport,
    AutoCloseable {
    private val wire = SpotifyWireClient(engine, token)

    override suspend fun read(target: PlaylistTarget): PlaylistRead {
        if (!playlistIdPattern.matches(target.playlist)) return PlaylistRead.Incomplete
        val account = wire.account()
        val profile = account.decode<SpotifyProfileWire>()
        return when {
            profile == null -> account.failure()
            profile.accountId.isBlank() -> PlaylistRead.Incomplete
            profile.accountId != target.account -> PlaylistRead.WrongAccount
            else -> readPlaylist(target)
        }
    }

    override suspend fun post(
        target: PlaylistTarget,
        items: List<SpotifyTrackUri>,
    ): WriteReceipt {
        if (!playlistIdPattern.matches(target.playlist) || items.size !in 1..SPOTIFY_APPEND_LIMIT) {
            return WriteReceipt.Rejected(SpotifyProblem.InvalidResponse)
        }
        return when (val reply = wire.append(target.playlist, items)) {
            is SpotifyReply.Denied -> {
                WriteReceipt.Rejected(reply.reason)
            }

            SpotifyReply.Failed -> {
                WriteReceipt.Uncertain
            }

            is SpotifyReply.Body -> {
                val version = reply.decode<SpotifySnapshotWire>()?.version
                if (version.isNullOrBlank()) WriteReceipt.Uncertain else WriteReceipt.Acknowledged
            }
        }
    }

    override fun close() = wire.close()

    private suspend fun readPlaylist(target: PlaylistTarget): PlaylistRead {
        val first = wire.playlist(target.playlist)
        val before = first.decode<SpotifyPlaylistWire>() ?: return first.failure()
        return if (before.id == target.playlist && before.version.isNotBlank()) {
            readPages(target, before.version)
        } else {
            PlaylistRead.Incomplete
        }
    }

    private suspend fun readPages(
        target: PlaylistTarget,
        before: String,
    ): PlaylistRead {
        val pages = mutableListOf<PlaylistPage>()
        var offset = 0
        repeat(MAX_READ_PAGES) {
            val reply = wire.page(target.playlist, offset)
            val page = reply.decode<SpotifyPageWire>()?.toPage(offset)
            if (page == null || offset + page.items.size == page.total) {
                return if (page == null) reply.failure() else verify(target, before, pages + page)
            }
            pages.add(page)
            offset += page.items.size
        }
        return PlaylistRead.Blocked(SpotifyProblem.ReadBudgetExceeded)
    }

    private suspend fun verify(
        target: PlaylistTarget,
        before: String,
        pages: List<PlaylistPage>,
    ): PlaylistRead {
        val last = wire.playlist(target.playlist)
        val after = last.decode<SpotifyPlaylistWire>() ?: return last.failure()
        return if (after.id == target.playlist) {
            verifyPlaylistRead(target, before, after.version, pages)
        } else {
            PlaylistRead.Incomplete
        }
    }
}

private inline fun <reified T> SpotifyReply.decode(): T? = (this as? SpotifyReply.Body)?.value?.decodeSpotify()

private fun SpotifyReply.failure(): PlaylistRead =
    when (this) {
        is SpotifyReply.Body -> PlaylistRead.Incomplete
        is SpotifyReply.Denied -> PlaylistRead.Blocked(reason)
        SpotifyReply.Failed -> PlaylistRead.Blocked(SpotifyProblem.Unavailable)
    }
