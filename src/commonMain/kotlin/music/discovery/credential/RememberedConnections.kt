package music.discovery.credential

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class LocalConnection(
    val provider: OptionalProvider,
    val reference: CredentialRef,
)

internal sealed interface ConnectionRecord {
    data class Present(
        val value: LocalConnection,
    ) : ConnectionRecord

    data object Absent : ConnectionRecord
}

/** Persistent local mapping. This interface cannot receive secret bytes. */
internal interface ConnectionMetadata {
    suspend fun lookup(provider: OptionalProvider): ConnectionRecord

    /** Create if absent, otherwise return the pre-existing record. */
    suspend fun reserve(
        provider: OptionalProvider,
        reference: CredentialRef,
    ): LocalConnection

    suspend fun clear(connection: LocalConnection)
}

internal data class LocalDisconnect(
    val removed: VaultChange,
    val remoteRevocation: RemoteRevocation = RemoteRevocation.NotAttempted,
)

internal enum class RemoteRevocation { NotAttempted }

/** Store orchestration only. A retained secret is not proof of a valid provider session. */
internal class RememberedConnections(
    private val metadata: ConnectionMetadata,
    private val vault: CredentialStore,
    private val newReference: () -> CredentialRef,
) {
    private val operations = Mutex()

    suspend fun store(
        provider: OptionalProvider,
        secret: CredentialMaterial,
    ): VaultChange =
        operations.withLock {
            // Write the non-secret reference first so a single app process can restore interrupted writes.
            val connection = metadata.reserve(provider, newReference())
            vault.put(connection.reference, secret)
        }

    suspend fun restore(provider: OptionalProvider): VaultRead =
        operations.withLock {
            when (val record = metadata.lookup(provider)) {
                ConnectionRecord.Absent -> VaultRead.Missing
                is ConnectionRecord.Present -> vault.read(record.value.reference)
            }
        }

    suspend fun forget(provider: OptionalProvider): LocalDisconnect =
        operations.withLock {
            val record = metadata.lookup(provider)
            if (record is ConnectionRecord.Present) {
                val outcome = vault.remove(record.value.reference)
                if (outcome == VaultChange.Done || outcome == VaultChange.Missing) {
                    metadata.clear(record.value)
                }
                LocalDisconnect(outcome)
            } else {
                LocalDisconnect(VaultChange.Missing)
            }
        }
}
