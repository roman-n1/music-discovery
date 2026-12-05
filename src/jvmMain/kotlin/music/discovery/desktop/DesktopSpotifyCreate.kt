package music.discovery.desktop

import androidx.sqlite.SQLiteException
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.credential.CredentialMaterial
import music.discovery.persistence.openLibrary
import music.discovery.provider.spotify.CreatePlaylistKey
import music.discovery.provider.spotify.CreatePlaylistResult
import music.discovery.provider.spotify.NewPlaylistName
import music.discovery.provider.spotify.SpotifyAccountRead
import music.discovery.provider.spotify.SpotifyCreateCoordinator
import music.discovery.provider.spotify.SpotifyCreateHttp
import music.discovery.provider.spotify.SpotifyHttpTransport
import java.io.IOException
import java.nio.file.Path

internal sealed interface SpotifyCreateReview {
    data object NoAccess : SpotifyCreateReview

    data class Ready(
        val key: CreatePlaylistKey,
    ) : SpotifyCreateReview
}

internal sealed interface SpotifyCreateResult {
    data object NoAccess : SpotifyCreateResult

    data object AccountChanged : SpotifyCreateResult

    data class Outcome(
        val result: CreatePlaylistResult,
    ) : SpotifyCreateResult
}

internal interface SpotifyCreateActions {
    suspend fun prepare(name: NewPlaylistName): SpotifyCreateReview

    suspend fun approve(expected: CreatePlaylistKey): SpotifyCreateResult

    suspend fun inspect(name: NewPlaylistName): SpotifyCreateResult
}

internal class DesktopSpotifyCreate(
    private val path: Path,
    private val engine: HttpClientEngine,
    private val access: SpotifyTokenAccess,
) : SpotifyCreateActions {
    override suspend fun prepare(name: NewPlaylistName): SpotifyCreateReview =
        withAccount<SpotifyCreateReview>(name, SpotifyCreateReview.NoAccess) { _, key ->
            SpotifyCreateReview.Ready(key)
        }

    override suspend fun approve(expected: CreatePlaylistKey): SpotifyCreateResult =
        withAccount<SpotifyCreateResult>(expected.name, SpotifyCreateResult.NoAccess) { token, key ->
            if (key == expected) {
                SpotifyCreateHttp(engine, token).use { http ->
                    withJournal(key, http, SpotifyCreateCoordinator::approve)
                }
            } else {
                SpotifyCreateResult.AccountChanged
            }
        }

    override suspend fun inspect(name: NewPlaylistName): SpotifyCreateResult =
        withAccount<SpotifyCreateResult>(name, SpotifyCreateResult.NoAccess) { token, key ->
            SpotifyCreateHttp(engine, token).use { http -> withJournal(key, http, SpotifyCreateCoordinator::inspect) }
        }

    private suspend fun <T> withAccount(
        name: NewPlaylistName,
        unavailable: T,
        operation: suspend (CredentialMaterial, CreatePlaylistKey) -> T,
    ): T =
        access.useToken(unavailable) { token ->
            val account = SpotifyHttpTransport(engine, token, privateOnly = true).use { it.currentAccount() }
            when (account) {
                is SpotifyAccountRead.Found -> operation(token, CreatePlaylistKey(account.accountId, name))
                else -> unavailable
            }
        }

    private suspend fun withJournal(
        key: CreatePlaylistKey,
        provider: SpotifyCreateHttp,
        operation: suspend (SpotifyCreateCoordinator, CreatePlaylistKey) -> CreatePlaylistResult,
    ): SpotifyCreateResult =
        withContext(Dispatchers.IO) {
            val result =
                try {
                    openLibrary(path).use { operation(SpotifyCreateCoordinator(it.createJournal, provider), key) }
                } catch (_: IOException) {
                    CreatePlaylistResult.Unavailable
                } catch (_: SQLiteException) {
                    CreatePlaylistResult.Unavailable
                }
            SpotifyCreateResult.Outcome(result)
        }
}
