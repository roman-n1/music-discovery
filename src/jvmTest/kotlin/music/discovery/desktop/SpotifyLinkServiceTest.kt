package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import music.discovery.credential.CredentialRef
import music.discovery.credential.CredentialStore
import music.discovery.credential.VaultChange
import music.discovery.credential.VaultRead
import music.discovery.provider.spotify.SpotifyTokens
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val CLIENT = "0123456789abcdef0123456789abcdef"
private const val ACCESS_MARKER = "pure-test-access-token"
private const val REFRESH_MARKER = "pure-test-refresh-token"

class SpotifyLinkServiceTest {
    @Test
    fun reopeningUsesLocalGrantThenExplicitTestRefreshesOnlyOnce() =
        runTest {
            withStorePath { path ->
                val vault = SpotifyFixtureVault()
                val auth = SpotifyFixtureAuth()
                service(path, vault, auth, KeyStorage.MacKeychain) { 1L }.use { local ->
                    val machine =
                        MachineStore(
                            spotifyLinkMachine(local),
                            SpotifyPhase.Running(SpotifyLinkOperation.Inspect),
                            this,
                            coroutineContext = StandardTestDispatcher(testScheduler),
                        )
                    try {
                        machine.state.first { it.context == SpotifyPhase.Ready(SpotifyLinkStatus.Missing) }
                        machine.dispatchAndAwait(SpotifyLinkOperation.Remember)
                        machine.state.first { it.context == SpotifyPhase.Ready(SpotifyLinkStatus.Stored) }
                    } finally {
                        machine.close()
                    }
                }
                service(path, vault, auth, KeyStorage.MacKeychain) { 5_000L }.use { reopened ->
                    assertEquals(SpotifyLinkStatus.Stored, reopened.perform(SpotifyLinkOperation.Inspect))
                    assertEquals(0, auth.refreshes)
                    assertEquals(0, auth.verifications)
                    assertEquals(SpotifyLinkStatus.Verified, reopened.perform(SpotifyLinkOperation.Test))
                    assertEquals(1, auth.refreshes)
                    assertEquals(1, auth.verifications)
                    assertEquals(SpotifyLinkStatus.Disconnected, reopened.perform(SpotifyLinkOperation.Disconnect))
                    assertEquals(SpotifyLinkStatus.Missing, reopened.perform(SpotifyLinkOperation.Inspect))
                }
                assertEquals(1, auth.authorizations)
                val persisted = Files.readAllBytes(path).decodeToString()
                assertFalse(persisted.contains(ACCESS_MARKER))
                assertFalse(persisted.contains(REFRESH_MARKER))
            }
        }

    @Test
    fun sessionOnlySurvivesNoReopenAndNeverWritesToTheVault() =
        runTest {
            withStorePath { path ->
                val vault = SpotifyFixtureVault()
                val auth = SpotifyFixtureAuth()
                service(path, vault, auth, KeyStorage.SessionOnly) { 1L }.use { local ->
                    assertEquals(SpotifyLinkStatus.SessionOnly, local.perform(SpotifyLinkOperation.Session))
                    assertEquals(SpotifyLinkStatus.Verified, local.perform(SpotifyLinkOperation.Test))
                }
                service(path, vault, auth, KeyStorage.SessionOnly) { 1L }.use { reopened ->
                    assertEquals(SpotifyLinkStatus.Missing, reopened.perform(SpotifyLinkOperation.Inspect))
                }
                assertEquals(0, vault.writes)
                assertEquals(0, auth.refreshes)
            }
        }
}

private fun service(
    path: Path,
    vault: CredentialStore,
    auth: SpotifyAuth,
    storage: KeyStorage,
    time: () -> Long,
): SpotifyLinkService {
    val prompt = SpotifyClientPrompt { SpotifyClientChoice.Entered(CLIENT) }
    return SpotifyLinkService(path, vault, prompt, auth, storage, time)
}

private class SpotifyFixtureAuth : SpotifyAuth {
    var authorizations = 0
        private set
    var refreshes = 0
        private set
    var verifications = 0
        private set

    override suspend fun connect(clientId: String): SpotifyAuthResult {
        authorizations++
        assertEquals(CLIENT, clientId)
        return result(100)
    }

    override suspend fun refresh(grant: SpotifyGrant): SpotifyAuthResult {
        refreshes++
        assertEquals(REFRESH_MARKER, grant.tokens.refresh.withBytes { it.decodeToString() })
        return result(6_000)
    }

    override suspend fun verify(grant: SpotifyGrant): SpotifyLinkStatus {
        verifications++
        assertEquals(ACCESS_MARKER, grant.tokens.access.withBytes { it.decodeToString() })
        return SpotifyLinkStatus.Verified
    }

    private fun result(expires: Long): SpotifyAuthResult.Granted {
        val access = CredentialMaterial(ACCESS_MARKER.encodeToByteArray())
        val refresh = CredentialMaterial(REFRESH_MARKER.encodeToByteArray())
        val tokens = SpotifyTokens(access, refresh, 60)
        return SpotifyAuthResult.Granted(SpotifyGrant(CLIENT, expires, tokens))
    }
}

private class SpotifyFixtureVault : CredentialStore {
    private val values = mutableMapOf<CredentialRef, ByteArray>()
    var writes = 0
        private set

    override suspend fun put(
        reference: CredentialRef,
        secret: CredentialMaterial,
    ): VaultChange {
        writes++
        secret.withBytes { values.put(reference, it.copyOf())?.fill(0) }
        return VaultChange.Done
    }

    override suspend fun read(reference: CredentialRef): VaultRead =
        values[reference]?.let { VaultRead.Found(CredentialMaterial(it)) } ?: VaultRead.Missing

    override suspend fun remove(reference: CredentialRef): VaultChange {
        val removed = values.remove(reference) ?: return VaultChange.Missing
        removed.fill(0)
        return VaultChange.Done
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withStorePath(work: suspend (Path) -> Unit) {
    val directory = createTempDirectory()
    try {
        work(directory.resolve("spotify.sqlite"))
    } finally {
        directory.deleteRecursively()
    }
}
