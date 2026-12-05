package music.discovery.desktop

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import music.discovery.credential.CredentialMaterial
import music.discovery.credential.CredentialRef
import music.discovery.credential.CredentialStore
import music.discovery.credential.OptionalProvider
import music.discovery.credential.RememberedConnections
import music.discovery.credential.VaultChange
import music.discovery.credential.VaultRead
import music.discovery.persistence.openLibrary
import java.io.IOException
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

internal enum class SpotifyRetention { Remembered, Session }

internal class SpotifyLinkService(
    private val path: Path,
    private val vault: CredentialStore,
    private val prompt: SpotifyClientPrompt,
    private val auth: SpotifyAuth,
    override val storage: KeyStorage,
    private val now: () -> Long = { Instant.now().toEpochMilli() },
) : SpotifyActions,
    SpotifyTokenAccess,
    AutoCloseable {
    private val mutex = Mutex()
    private val session = LocalSecretSession()

    override suspend fun perform(operation: SpotifyLinkOperation): SpotifyLinkStatus =
        mutex.withLock {
            when (operation) {
                SpotifyLinkOperation.Inspect -> {
                    inspect()
                }

                SpotifyLinkOperation.Remember -> {
                    when (storage) {
                        KeyStorage.MacKeychain -> connect(SpotifyRetention.Remembered)
                        KeyStorage.SessionOnly -> SpotifyLinkStatus.Unavailable
                    }
                }

                SpotifyLinkOperation.Session -> {
                    connect(SpotifyRetention.Session)
                }

                SpotifyLinkOperation.Test -> {
                    test()
                }

                SpotifyLinkOperation.Disconnect -> {
                    disconnect()
                }
            }
        }

    override suspend fun <T> useToken(
        unavailable: T,
        mode: SpotifyTokenUse,
        operation: suspend (CredentialMaterial) -> T,
    ): T =
        mutex.withLock {
            withGrant({ unavailable }) { grant, retention ->
                when (mode) {
                    SpotifyTokenUse.Active -> {
                        if (now() < grant.expiresAt) operation(grant.tokens.access) else unavailable
                    }

                    SpotifyTokenUse.ExplicitRefresh -> {
                        refresh(grant, retention, { unavailable }) { operation(it.tokens.access) }
                    }
                }
            }
        }

    override fun close() = session.close()

    private suspend fun connect(retention: SpotifyRetention): SpotifyLinkStatus =
        when (val chosen = prompt.choose()) {
            SpotifyClientChoice.Cancelled -> {
                SpotifyLinkStatus.Unchanged
            }

            SpotifyClientChoice.Invalid -> {
                SpotifyLinkStatus.InvalidClientId
            }

            is SpotifyClientChoice.Entered -> {
                when (val result = auth.connect(chosen.id)) {
                    is SpotifyAuthResult.Granted -> result.grant.use { store(it, retention) }
                    is SpotifyAuthResult.Failed -> result.reason
                }
            }
        }

    private suspend fun inspect(): SpotifyLinkStatus = withGrant({ it }) { _, retention -> retention.status() }

    private suspend fun test(): SpotifyLinkStatus =
        withGrant({ it }) { grant, retention ->
            val checked = if (now() >= grant.expiresAt) SpotifyLinkStatus.Expired else auth.verify(grant)
            if (checked == SpotifyLinkStatus.Expired) refresh(grant, retention, { it }, auth::verify) else checked
        }

    private suspend fun <T> refresh(
        grant: SpotifyGrant,
        retention: SpotifyRetention,
        failure: (SpotifyLinkStatus) -> T,
        onReady: suspend (SpotifyGrant) -> T,
    ): T =
        when (val refreshed = auth.refresh(grant)) {
            is SpotifyAuthResult.Failed -> {
                failure(refreshed.reason)
            }

            is SpotifyAuthResult.Granted -> {
                refreshed.grant.use {
                    val saved = store(it, retention)
                    if (saved == retention.status()) onReady(it) else failure(saved)
                }
            }
        }

    private suspend fun store(
        grant: SpotifyGrant,
        retention: SpotifyRetention,
    ): SpotifyLinkStatus =
        grant.encoded().use { payload ->
            when (retention) {
                SpotifyRetention.Session -> {
                    session.keep(payload).toStatus(SpotifyLinkStatus.SessionOnly)
                }

                SpotifyRetention.Remembered -> {
                    val saved = withVault(VaultChange.Unavailable) { it.store(OptionalProvider.Spotify, payload) }
                    if (saved == VaultChange.Done) session.clear()
                    saved.toStatus(SpotifyLinkStatus.Stored)
                }
            }
        }

    private suspend fun <T> withGrant(
        failure: (SpotifyLinkStatus) -> T,
        work: suspend (SpotifyGrant, SpotifyRetention) -> T,
    ): T {
        val local = session.access()
        val retention = if (local is VaultRead.Found) SpotifyRetention.Session else SpotifyRetention.Remembered
        val available =
            if (local == VaultRead.Missing && storage == KeyStorage.MacKeychain) {
                withVault(VaultRead.Unavailable) { it.restore(OptionalProvider.Spotify) }
            } else {
                local
            }
        return when (available) {
            VaultRead.Missing -> {
                failure(SpotifyLinkStatus.Missing)
            }

            VaultRead.Locked -> {
                failure(SpotifyLinkStatus.Locked)
            }

            VaultRead.Unavailable -> {
                failure(SpotifyLinkStatus.Unavailable)
            }

            is VaultRead.Found -> {
                available.secret.use {
                    val grant = it.decodeSpotifyGrant() ?: return@use failure(SpotifyLinkStatus.InvalidLocalData)
                    grant.use { decoded -> work(decoded, retention) }
                }
            }
        }
    }

    private suspend fun disconnect(): SpotifyLinkStatus {
        session.clear()
        if (storage == KeyStorage.SessionOnly) return SpotifyLinkStatus.Disconnected
        val removed = withVault(VaultChange.Unavailable) { it.forget(OptionalProvider.Spotify).removed }
        return removed.toStatus(SpotifyLinkStatus.Disconnected)
    }

    private suspend fun <T> withVault(
        unavailable: T,
        work: suspend (RememberedConnections) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(path).use { room ->
                    val local = RememberedConnections(room.connections, vault, ::freshSpotifyReference)
                    work(local)
                }
            } catch (_: SQLiteException) {
                unavailable
            } catch (_: IOException) {
                unavailable
            }
        }
}

private fun freshSpotifyReference(): CredentialRef = CredentialRef(UUID.randomUUID().toString())

private fun SpotifyRetention.status(): SpotifyLinkStatus =
    when (this) {
        SpotifyRetention.Remembered -> SpotifyLinkStatus.Stored
        SpotifyRetention.Session -> SpotifyLinkStatus.SessionOnly
    }

private fun VaultChange.toStatus(success: SpotifyLinkStatus): SpotifyLinkStatus =
    when (this) {
        VaultChange.Done -> success
        VaultChange.Missing -> if (success == SpotifyLinkStatus.Disconnected) success else SpotifyLinkStatus.Unavailable
        VaultChange.Locked -> SpotifyLinkStatus.Locked
        VaultChange.Unavailable -> SpotifyLinkStatus.Unavailable
    }
