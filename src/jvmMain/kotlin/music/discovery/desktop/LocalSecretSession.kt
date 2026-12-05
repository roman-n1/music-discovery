package music.discovery.desktop

import music.discovery.credential.CredentialMaterial
import music.discovery.credential.VaultChange
import music.discovery.credential.VaultRead

internal class LocalSecretSession : AutoCloseable {
    private var slot: SessionSlot = SessionSlot.Empty

    @Synchronized
    fun access(): VaultRead =
        when (val current = slot) {
            is SessionSlot.Active -> current.secret.withBytes { VaultRead.Found(CredentialMaterial(it)) }
            SessionSlot.Closed -> VaultRead.Unavailable
            SessionSlot.Empty -> VaultRead.Missing
        }

    @Synchronized
    fun keep(material: CredentialMaterial): VaultChange {
        if (slot == SessionSlot.Closed) return VaultChange.Unavailable
        clear()
        slot = SessionSlot.Active(material.withBytes { CredentialMaterial(it) })
        return VaultChange.Done
    }

    @Synchronized
    fun clear() {
        val current = slot
        if (current is SessionSlot.Active) {
            current.secret.close()
            slot = SessionSlot.Empty
        }
    }

    @Synchronized
    override fun close() {
        clear()
        slot = SessionSlot.Closed
    }
}

private sealed interface SessionSlot {
    data object Empty : SessionSlot

    data class Active(
        val secret: CredentialMaterial,
    ) : SessionSlot

    data object Closed : SessionSlot
}
