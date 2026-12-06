package music.discovery.credential

import kotlin.jvm.JvmInline

internal enum class OptionalProvider { LastFm, Spotify, LastFmTransfer }

@JvmInline
internal value class CredentialRef(
    val value: String,
) {
    init {
        require(value.isNotBlank())
    }
}

/** Caller owns the material and must close it. Never serialize it or put it in a screen snapshot. */
internal class CredentialMaterial(
    bytes: ByteArray,
) : AutoCloseable {
    private val payload = bytes.copyOf()
    private var closed = false

    init {
        require(payload.isNotEmpty())
    }

    fun <T> withBytes(use: (ByteArray) -> T): T {
        check(!closed)
        val scratch = payload.copyOf()
        return try {
            use(scratch)
        } finally {
            scratch.fill(0)
        }
    }

    override fun close() {
        payload.fill(0)
        closed = true
    }

    override fun toString(): String = "CredentialMaterial(<redacted>)"
}

internal sealed interface VaultRead {
    data class Found(
        val secret: CredentialMaterial,
    ) : VaultRead

    data object Missing : VaultRead

    data object Locked : VaultRead

    data object Unavailable : VaultRead
}

internal enum class VaultChange { Done, Missing, Locked, Unavailable }

internal interface CredentialStore {
    /** Upserts this slot in the OS backing store; never writes to the application's database. */
    suspend fun put(
        reference: CredentialRef,
        secret: CredentialMaterial,
    ): VaultChange

    suspend fun read(reference: CredentialRef): VaultRead

    suspend fun remove(reference: CredentialRef): VaultChange
}
