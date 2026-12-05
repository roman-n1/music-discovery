package music.discovery.persistence

import music.discovery.credential.ConnectionMetadata
import music.discovery.credential.ConnectionRecord
import music.discovery.credential.CredentialRef
import music.discovery.credential.LocalConnection
import music.discovery.credential.OptionalProvider

internal class RoomConnectionMetadata(
    private val dao: ConnectionsDao,
) : ConnectionMetadata {
    override suspend fun lookup(provider: OptionalProvider): ConnectionRecord {
        val row = dao.connection(provider.name) ?: return ConnectionRecord.Absent
        return ConnectionRecord.Present(LocalConnection(provider, CredentialRef(row.reference)))
    }

    override suspend fun reserve(
        provider: OptionalProvider,
        reference: CredentialRef,
    ): LocalConnection {
        val row = dao.reserve(ConnectionRow(provider.name, reference.value))
        return LocalConnection(provider, CredentialRef(row.reference))
    }

    override suspend fun clear(connection: LocalConnection) {
        dao.clear(connection.provider.name, connection.reference.value)
    }
}
