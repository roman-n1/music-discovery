package music.discovery.credential

import kotlinx.coroutines.test.runTest
import music.discovery.persistence.openLibrary
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

private val id = CredentialRef("local-opaque-reference")
private val provider = OptionalProvider.LastFm
private const val TEST_MARKER = "synthetic-credential-should-not-enter-local-database"

class RememberedConnectionsTest {
    @Test
    fun restoredSecretComesFromVaultAndLockedDisconnectKeepsItsReference() =
        runTest {
            withDatabase { database ->
                val vault = FakeOsVault()
                rememberLastFm(database, vault)
                openLibrary(database).use { room ->
                    val connections = RememberedConnections(room.connections, vault) { error("Not reserving a slot") }
                    val found = assertIs<VaultRead.Found>(connections.restore(provider))
                    found.secret.use { secret ->
                        secret.withBytes { assertContentEquals(TEST_MARKER.encodeToByteArray(), it) }
                    }
                    vault.mode = Access.Locked
                    assertEquals(VaultRead.Locked, connections.restore(provider))
                    assertEquals(LocalDisconnect(VaultChange.Locked), connections.forget(provider))
                    assertIs<ConnectionRecord.Present>(room.connections.lookup(provider))

                    vault.mode = Access.Available
                    assertEquals(LocalDisconnect(VaultChange.Done), connections.forget(provider))
                    assertEquals(VaultRead.Missing, connections.restore(provider))
                    assertEquals(ConnectionRecord.Absent, room.connections.lookup(provider))
                }
                assertFalse(Files.readAllBytes(database).decodeToString().contains(TEST_MARKER))
                assertEquals(VaultRead.Missing, vault.read(id))
            }
        }

    @Test
    fun reservedMetadataDoesNotClaimConnectionIfVaultWriteWasUnavailable() =
        runTest {
            withDatabase { database ->
                val vault = FakeOsVault()
                vault.mode = Access.Unavailable
                openLibrary(database).use { room ->
                    val connections = RememberedConnections(room.connections, vault) { id }
                    CredentialMaterial(TEST_MARKER.encodeToByteArray()).use {
                        assertEquals(VaultChange.Unavailable, connections.store(provider, it))
                    }
                }
                openLibrary(database).use { room ->
                    val connections = RememberedConnections(room.connections, vault) { error("Not reserving a slot") }
                    assertEquals(VaultRead.Unavailable, connections.restore(provider))
                    vault.mode = Access.Available
                    assertEquals(VaultRead.Missing, connections.restore(provider))
                }
            }
        }

    private suspend fun rememberLastFm(
        database: Path,
        vault: CredentialStore,
    ) {
        openLibrary(database).use { room ->
            val connections = RememberedConnections(room.connections, vault) { id }
            CredentialMaterial(TEST_MARKER.encodeToByteArray()).use {
                assertFalse(it.toString().contains(TEST_MARKER))
                assertEquals(VaultChange.Done, connections.store(provider, it))
            }
        }
    }
}

private enum class Access { Available, Locked, Unavailable }

private class FakeOsVault : CredentialStore {
    var mode = Access.Available
    private val entries = mutableMapOf<CredentialRef, ByteArray>()

    override suspend fun put(
        reference: CredentialRef,
        secret: CredentialMaterial,
    ): VaultChange =
        when (mode) {
            Access.Locked -> {
                VaultChange.Locked
            }

            Access.Unavailable -> {
                VaultChange.Unavailable
            }

            Access.Available -> {
                val previous = secret.withBytes { entries.put(reference, it.copyOf()) }
                previous?.fill(0)
                VaultChange.Done
            }
        }

    override suspend fun read(reference: CredentialRef): VaultRead =
        when (mode) {
            Access.Locked -> VaultRead.Locked
            Access.Unavailable -> VaultRead.Unavailable
            Access.Available -> entries[reference]?.let { VaultRead.Found(CredentialMaterial(it)) } ?: VaultRead.Missing
        }

    override suspend fun remove(reference: CredentialRef): VaultChange =
        when (mode) {
            Access.Locked -> {
                VaultChange.Locked
            }

            Access.Unavailable -> {
                VaultChange.Unavailable
            }

            Access.Available -> {
                val prior = entries.remove(reference)
                if (prior == null) {
                    VaultChange.Missing
                } else {
                    prior.fill(0)
                    VaultChange.Done
                }
            }
        }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withDatabase(test: suspend (Path) -> Unit) {
    val directory = createTempDirectory()
    try {
        test(directory.resolve("library.sqlite"))
    } finally {
        directory.deleteRecursively()
    }
}
