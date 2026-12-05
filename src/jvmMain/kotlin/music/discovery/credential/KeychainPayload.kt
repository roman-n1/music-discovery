package music.discovery.credential

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation
import com.sun.jna.platform.mac.CoreFoundation.CFDataRef
import com.sun.jna.platform.mac.CoreFoundation.CFIndex
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef

private const val MAX_CREDENTIAL_BYTES = 64 * 1024

internal fun keychainMaterial(pointer: Pointer?): VaultRead {
    if (pointer == null) return VaultRead.Unavailable
    return CFTypeRef(pointer).releasing { result ->
        if (!result.isTypeID(CoreFoundation.DATA_TYPE_ID)) return@releasing VaultRead.Unavailable
        val data = CFDataRef(pointer)
        val length = data.length
        if (length !in 1..MAX_CREDENTIAL_BYTES) return@releasing VaultRead.Unavailable
        val bytes = data.bytePtr.getByteArray(0, length)
        try {
            VaultRead.Found(CredentialMaterial(bytes))
        } finally {
            bytes.fill(0)
        }
    }
}

internal fun keychainData(bytes: ByteArray): CFDataRef {
    require(bytes.size in 1..MAX_CREDENTIAL_BYTES)
    return Memory(bytes.size.toLong()).use { input ->
        try {
            input.write(0, bytes, 0, bytes.size)
            CoreFoundation.INSTANCE.CFDataCreate(null, input, CFIndex(bytes.size.toLong()))
        } finally {
            input.clear()
        }
    }
}
