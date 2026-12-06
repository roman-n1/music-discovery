package music.discovery.desktop

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import music.discovery.credential.CredentialMaterial
import music.discovery.credential.CredentialRef
import music.discovery.credential.CredentialStore
import music.discovery.credential.OptionalProvider
import music.discovery.credential.RememberedConnections
import music.discovery.credential.VaultChange
import music.discovery.credential.VaultRead
import music.discovery.persistence.openLibrary
import music.discovery.provider.lastfmimport.TransferKey
import music.discovery.provider.lastfmimport.TransferSession
import java.awt.Component
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import javax.swing.JCheckBox
import javax.swing.JOptionPane
import javax.swing.JPasswordField

internal class TransferSetup(
    val key: TransferKey,
    val storage: KeyStorage,
)

internal class TransferGrant(
    val key: TransferKey,
    val session: TransferSession,
)

internal suspend fun promptTransferAccess(
    owner: Component,
    storage: KeyStorage,
): TransferSetup? =
    withContext(Dispatchers.Swing) {
        val key = JPasswordField(32)
        val secret = JPasswordField(32)
        val remember = JCheckBox(desktopText("lfTransferRemember"))
        val fields = mutableListOf(desktopText("lfTransferKey"), key, desktopText("lfTransferSecret"), secret)
        if (storage == KeyStorage.MacKeychain) fields.add(remember)
        val result =
            JOptionPane.showConfirmDialog(
                owner,
                fields.toTypedArray(),
                desktopText("lfTransferConnect"),
                JOptionPane.OK_CANCEL_OPTION,
            )
        val first = key.password
        val second = secret.password
        try {
            val accepted = result == JOptionPane.OK_OPTION && first.isSafeKey() && second.isSafeKey()
            val save = if (remember.isSelected) KeyStorage.MacKeychain else KeyStorage.SessionOnly
            if (accepted) TransferSetup(TransferKey(String(first), String(second)), save) else null
        } finally {
            first.fill('\u0000')
            second.fill('\u0000')
            key.text = ""
            secret.text = ""
        }
    }

private fun CharArray.isSafeKey(): Boolean = size in 1..MAX_KEY && all(Char::isKeyCharacter)

private fun Char.isKeyCharacter(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

internal class LastFmTransferAccess(
    private val library: Path,
    private val vault: CredentialStore,
    private val storage: KeyStorage,
) : AutoCloseable {
    private val cached = LocalSecretSession()

    suspend fun save(
        grant: TransferGrant,
        destination: KeyStorage,
    ): Boolean {
        val wire = GrantWire(grant.key.key, grant.key.secret, grant.session.account, grant.session.key)
        val bytes = Json.encodeToString(wire).encodeToByteArray()
        val saved =
            try {
                CredentialMaterial(bytes).use { material ->
                    when (destination) {
                        KeyStorage.SessionOnly -> cached.keep(material)
                        KeyStorage.MacKeychain -> localVault(VaultChange.Unavailable) { saveGrant(it, material) }
                    }
                }
            } finally {
                bytes.fill(0)
            }
        if (destination == KeyStorage.MacKeychain && saved == VaultChange.Done) cached.clear()
        return saved == VaultChange.Done
    }

    suspend fun restore(): TransferGrant? {
        val session = cached.access()
        val active =
            if (session == VaultRead.Missing && storage == KeyStorage.MacKeychain) {
                localVault(VaultRead.Unavailable) { it.restore(OptionalProvider.LastFmTransfer) }
            } else {
                session
            }
        return (active as? VaultRead.Found)?.secret?.use { material ->
            material.withBytes { readGrant(it) }
        }
    }

    suspend fun forget(): Boolean {
        cached.clear()
        if (storage != KeyStorage.MacKeychain) return true
        val status = localVault(VaultChange.Unavailable) { it.forget(OptionalProvider.LastFmTransfer).removed }
        return status == VaultChange.Done || status == VaultChange.Missing
    }

    override fun close() = cached.close()

    private suspend fun <T> localVault(
        unavailable: T,
        action: suspend (RememberedConnections) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(library).use {
                    val reference = { CredentialRef(UUID.randomUUID().toString()) }
                    val saved = RememberedConnections(it.connections, vault, reference)
                    action(saved)
                }
            } catch (_: SQLiteException) {
                unavailable
            } catch (_: IOException) {
                unavailable
            }
        }
}

private suspend fun saveGrant(
    saved: RememberedConnections,
    material: CredentialMaterial,
): VaultChange = saved.store(OptionalProvider.LastFmTransfer, material)

private fun readGrant(bytes: ByteArray): TransferGrant? =
    try {
        val wire = Json.decodeFromString<GrantWire>(bytes.decodeToString())
        TransferGrant(TransferKey(wire.key, wire.secret), TransferSession(wire.account, wire.session))
    } catch (_: IllegalArgumentException) {
        null
    }

@Serializable
private data class GrantWire(
    val key: String,
    val secret: String,
    val account: String,
    val session: String,
) {
    override fun toString(): String = "GrantWire(<redacted>)"
}

private const val MAX_KEY = 128
