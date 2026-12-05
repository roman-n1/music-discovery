package music.discovery.provider.spotify

import io.ktor.client.engine.HttpClientEngine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import music.discovery.credential.CredentialMaterial

@Serializable
internal data class SpotifyNewPlaylistBody(
    val name: String,
    @SerialName("public") val publicPlaylist: Boolean,
    val collaborative: Boolean,
)

@Serializable
private data class CreatedPlaylistWire(
    val id: String,
    val name: String,
    @SerialName("public") val publicPlaylist: Boolean? = null,
    val collaborative: Boolean? = null,
)

internal class SpotifyCreateHttp(
    engine: HttpClientEngine,
    token: CredentialMaterial,
) : CreatePlaylistTransport,
    AutoCloseable {
    private val wire = SpotifyWireClient(engine, token)

    override suspend fun create(name: NewPlaylistName): CreatePlaylistOutcome =
        when (val reply = wire.createPlaylist(name)) {
            is SpotifyReply.Body -> reply.value.created(name)
            is SpotifyReply.Denied -> CreatePlaylistOutcome.Denied(reply.reason.playlistDenial())
            SpotifyReply.Failed -> CreatePlaylistOutcome.InDoubt
        }

    override fun close() = wire.close()
}

private fun String.created(expected: NewPlaylistName): CreatePlaylistOutcome {
    val actual = decodeSpotify<CreatedPlaylistWire>() ?: return CreatePlaylistOutcome.InDoubt
    val profileUnlisted = actual.publicPlaylist == false && actual.collaborative == false
    return if (profileUnlisted && actual.name == expected.value && validPlaylistId(actual.id)) {
        CreatePlaylistOutcome.Created(actual.id)
    } else {
        CreatePlaylistOutcome.InDoubt
    }
}

private fun SpotifyProblem.playlistDenial(): PlaylistDenial =
    when (this) {
        SpotifyProblem.AuthenticationRequired -> PlaylistDenial.Authorization
        SpotifyProblem.Forbidden -> PlaylistDenial.Permission
        SpotifyProblem.QuotaExceeded, is SpotifyProblem.Throttled -> PlaylistDenial.Limit
        else -> PlaylistDenial.Invalid
    }
