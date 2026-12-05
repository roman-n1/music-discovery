package music.discovery.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import music.discovery.credential.CredentialMaterial
import music.discovery.provider.spotify.SpotifyTokens
import music.discovery.provider.spotify.isSpotifyClientId
import music.discovery.recipeJson

internal class SpotifyGrant(
    val clientId: String,
    val expiresAt: Long,
    val tokens: SpotifyTokens,
) : AutoCloseable {
    init {
        require(isSpotifyClientId(clientId) && expiresAt > 0)
    }

    override fun close() = tokens.close()

    override fun toString(): String = "SpotifyGrant(<redacted>)"
}

internal fun SpotifyGrant.encoded(): CredentialMaterial {
    val access = tokens.access.withBytes { it.decodeToString() }
    val refresh = tokens.refresh.withBytes { it.decodeToString() }
    val wire = StoredSpotifyGrant(1, clientId, expiresAt, access, refresh)
    return recipeJson.encodeToString(wire).toMaterial()
}

internal fun CredentialMaterial.decodeSpotifyGrant(): SpotifyGrant? =
    try {
        val wire = withBytes { recipeJson.decodeFromString<StoredSpotifyGrant>(it.decodeToString()) }
        wire.decode()
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

@Serializable
private class StoredSpotifyGrant(
    val schema: Int,
    val clientId: String,
    val expiresAt: Long,
    val access: String,
    val refresh: String,
) {
    fun decode(): SpotifyGrant? {
        val invalid = schema != 1 || !isSpotifyClientId(clientId) || expiresAt <= 0
        if (invalid || access.isBlank() || refresh.isBlank()) return null
        val tokens = SpotifyTokens(access.toMaterial(), refresh.toMaterial(), 0)
        return SpotifyGrant(clientId, expiresAt, tokens)
    }
}

private fun String.toMaterial(): CredentialMaterial {
    val bytes = encodeToByteArray()
    return try {
        CredentialMaterial(bytes)
    } finally {
        bytes.fill(0)
    }
}
