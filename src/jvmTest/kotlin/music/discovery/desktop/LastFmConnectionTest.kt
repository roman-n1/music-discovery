package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import music.discovery.credential.CredentialRef
import music.discovery.credential.CredentialStore
import music.discovery.credential.VaultChange
import music.discovery.credential.VaultRead
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

private val key = "MockApiKeyOnly".encodeToByteArray()

class LastFmConnectionTest {
    @Test
    fun rememberingAndRestoringDoNotSendTheKeyUntilTestIsExplicit() =
        runTest {
            withPath { path ->
                val vault = MemoryVault()
                val probe = RecordingProbe()
                service(path, vault, probe).use { first ->
                    val store =
                        MachineStore(
                            integrationMachine(first),
                            IntegrationPhase.Working(LastFmOperation.Inspect),
                            this,
                            coroutineContext = StandardTestDispatcher(testScheduler),
                        )
                    try {
                        store.state.first { it.context == IntegrationPhase.Ready(LastFmStatus.NotConfigured) }
                        store.dispatchAndAwait(LastFmOperation.Remember)
                        store.state.first { it.context == IntegrationPhase.Ready(LastFmStatus.Stored) }
                        assertEquals(0, probe.requests)
                    } finally {
                        store.close()
                    }
                }
                service(path, vault, probe).use { reopened ->
                    assertEquals(LastFmStatus.Stored, reopened.perform(LastFmOperation.Inspect))
                    assertEquals(0, probe.requests)
                    assertEquals(LastFmStatus.Verified, reopened.perform(LastFmOperation.Test))
                    assertEquals(1, probe.requests)
                    assertEquals(LastFmStatus.Disconnected, reopened.perform(LastFmOperation.Disconnect))
                }
                service(path, vault, probe).use { reopened ->
                    assertEquals(LastFmStatus.NotConfigured, reopened.perform(LastFmOperation.Inspect))
                }
                assertEquals(1, probe.requests)
            }
        }

    @Test
    fun sessionOnlyDoesNotWriteToTheVaultOrSurviveReopening() =
        runTest {
            withPath { path ->
                val vault = MemoryVault()
                val probe = RecordingProbe()
                service(path, vault, probe, KeyStorage.SessionOnly).use { first ->
                    assertEquals(LastFmStatus.Unavailable, first.perform(LastFmOperation.Remember))
                    assertEquals(LastFmStatus.SessionOnly, first.perform(LastFmOperation.SessionOnly))
                    assertEquals(LastFmStatus.Verified, first.perform(LastFmOperation.Test))
                }
                service(path, vault, probe, KeyStorage.SessionOnly).use { reopened ->
                    assertEquals(LastFmStatus.NotConfigured, reopened.perform(LastFmOperation.Inspect))
                }
                assertEquals(0, vault.writes)
                assertEquals(1, probe.requests)
            }
        }

    @Test
    fun probeSendsOnlyThePublicExampleAndMapsCredentialRejection() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals("ws.audioscrobbler.com", request.url.host)
                    assertEquals("Cher", request.url.parameters["artist"])
                    assertEquals("Believe", request.url.parameters["track"])
                    assertEquals(key.decodeToString(), request.url.parameters["api_key"])
                    respond("""{"error":10,"message":"ignored upstream detail"}""")
                }
            engine.use {
                val probe = LastFmCredentialProbe(engine)
                CredentialMaterial(key).use { secret ->
                    assertEquals(LastFmStatus.Rejected, probe.validate(secret))
                }
            }
        }

    private fun service(
        path: Path,
        vault: MemoryVault,
        probe: RecordingProbe,
        storage: KeyStorage = KeyStorage.MacKeychain,
    ): LastFmConnections =
        LastFmConnections(
            path,
            vault,
            LastFmCredentialPrompt { use -> CredentialMaterial(key).use { use(it) } },
            probe,
            storage,
        )
}

private class RecordingProbe : LastFmCredentialTest {
    var requests: Int = 0
        private set

    override suspend fun validate(secret: CredentialMaterial): LastFmStatus {
        requests++
        secret.withBytes { assertContentEquals(key, it) }
        return LastFmStatus.Verified
    }
}

private class MemoryVault : CredentialStore {
    private val slots = mutableMapOf<CredentialRef, ByteArray>()
    var writes: Int = 0
        private set

    override suspend fun put(
        reference: CredentialRef,
        secret: CredentialMaterial,
    ): VaultChange {
        writes++
        secret.withBytes { slots.put(reference, it.copyOf())?.fill(0) }
        return VaultChange.Done
    }

    override suspend fun read(reference: CredentialRef): VaultRead =
        slots[reference]?.let { VaultRead.Found(CredentialMaterial(it)) } ?: VaultRead.Missing

    override suspend fun remove(reference: CredentialRef): VaultChange {
        val found = slots.remove(reference) ?: return VaultChange.Missing
        found.fill(0)
        return VaultChange.Done
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withPath(block: suspend (Path) -> Unit) {
    val dir = createTempDirectory()
    try {
        block(dir.resolve("library.sqlite"))
    } finally {
        dir.deleteRecursively()
    }
}
