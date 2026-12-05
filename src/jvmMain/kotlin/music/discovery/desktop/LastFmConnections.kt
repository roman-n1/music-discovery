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
import java.util.UUID

internal enum class LastFmOperation : actron.core.Action { Inspect, Remember, SessionOnly, Test, Disconnect }

internal enum class LastFmStatus {
    NotConfigured,
    Stored,
    SessionOnly,
    KeychainLocked,
    Unavailable,
    Verified,
    Rejected,
    TestFailed,
    InvalidInput,
    Disconnected,
    Unchanged,
}

internal enum class KeyStorage { MacKeychain, SessionOnly }

internal enum class LastFmKeyState { Missing, Locked, Unavailable }

internal fun interface LastFmActions {
    val storage: KeyStorage get() = KeyStorage.SessionOnly

    suspend fun perform(operation: LastFmOperation): LastFmStatus
}

internal fun interface LastFmCredentialPrompt {
    suspend fun withKey(use: suspend (CredentialMaterial) -> LastFmStatus): LastFmStatus
}

internal fun interface LastFmCredentialTest {
    suspend fun validate(secret: CredentialMaterial): LastFmStatus
}

internal class LastFmConnections(
    private val path: Path,
    private val vault: CredentialStore,
    private val prompt: LastFmCredentialPrompt,
    private val test: LastFmCredentialTest,
    override val storage: KeyStorage,
) : LastFmActions,
    AutoCloseable {
    private val session = LocalSecretSession()
    private val commands = Mutex()

    override suspend fun perform(operation: LastFmOperation): LastFmStatus =
        commands.withLock {
            when (operation) {
                LastFmOperation.Inspect -> {
                    inspect()
                }

                LastFmOperation.Remember -> {
                    when (storage) {
                        KeyStorage.MacKeychain -> prompt.withKey(::remember)
                        KeyStorage.SessionOnly -> LastFmStatus.Unavailable
                    }
                }

                LastFmOperation.SessionOnly -> {
                    prompt.withKey(::keepUntilExit)
                }

                LastFmOperation.Test -> {
                    validate()
                }

                LastFmOperation.Disconnect -> {
                    disconnect()
                }
            }
        }

    suspend fun <T> useActiveKey(
        failure: (LastFmKeyState) -> T,
        work: suspend (CredentialMaterial) -> T,
    ): T =
        commands.withLock {
            when (val active = activeKey()) {
                is VaultRead.Found -> active.secret.use { work(it) }
                VaultRead.Missing -> failure(LastFmKeyState.Missing)
                VaultRead.Locked -> failure(LastFmKeyState.Locked)
                VaultRead.Unavailable -> failure(LastFmKeyState.Unavailable)
            }
        }

    override fun close() = session.close()

    private suspend fun inspect(): LastFmStatus =
        when (val cached = session.access()) {
            is VaultRead.Found -> cached.secret.use { LastFmStatus.SessionOnly }
            VaultRead.Unavailable -> LastFmStatus.Unavailable
            else -> fromVault().status()
        }

    private suspend fun validate(): LastFmStatus =
        when (val active = activeKey()) {
            is VaultRead.Found -> active.secret.use { test.validate(it) }
            else -> active.status()
        }

    private suspend fun activeKey(): VaultRead {
        val cached = session.access()
        return if (cached == VaultRead.Missing) fromVault() else cached
    }

    private suspend fun remember(material: CredentialMaterial): LastFmStatus {
        val stored = runWithVault(VaultChange.Unavailable) { it.store(OptionalProvider.LastFm, material) }
        return when (stored) {
            VaultChange.Done -> {
                session.clear()
                LastFmStatus.Stored
            }

            VaultChange.Locked -> {
                LastFmStatus.KeychainLocked
            }

            VaultChange.Missing, VaultChange.Unavailable -> {
                LastFmStatus.Unavailable
            }
        }
    }

    private fun keepUntilExit(material: CredentialMaterial): LastFmStatus =
        if (session.keep(material) == VaultChange.Done) LastFmStatus.SessionOnly else LastFmStatus.Unavailable

    private suspend fun fromVault(): VaultRead =
        when (storage) {
            KeyStorage.SessionOnly -> VaultRead.Missing
            KeyStorage.MacKeychain -> runWithVault(VaultRead.Unavailable) { it.restore(OptionalProvider.LastFm) }
        }

    private suspend fun disconnect(): LastFmStatus {
        session.clear()
        if (storage == KeyStorage.SessionOnly) return LastFmStatus.Disconnected
        val outcome = runWithVault(VaultChange.Unavailable) { it.forget(OptionalProvider.LastFm).removed }
        return when (outcome) {
            VaultChange.Done, VaultChange.Missing -> LastFmStatus.Disconnected
            VaultChange.Locked -> LastFmStatus.KeychainLocked
            VaultChange.Unavailable -> LastFmStatus.Unavailable
        }
    }

    private suspend fun <T> runWithVault(
        unavailable: T,
        block: suspend (RememberedConnections) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(path).use { room ->
                    val saved = RememberedConnections(room.connections, vault) { freshReference() }
                    block(saved)
                }
            } catch (_: SQLiteException) {
                unavailable
            } catch (_: IOException) {
                unavailable
            }
        }
}

private fun freshReference(): CredentialRef = CredentialRef(UUID.randomUUID().toString())

private fun VaultRead.status(): LastFmStatus =
    when (this) {
        is VaultRead.Found -> secret.use { LastFmStatus.Stored }
        VaultRead.Locked -> LastFmStatus.KeychainLocked
        VaultRead.Missing -> LastFmStatus.NotConfigured
        VaultRead.Unavailable -> LastFmStatus.Unavailable
    }
