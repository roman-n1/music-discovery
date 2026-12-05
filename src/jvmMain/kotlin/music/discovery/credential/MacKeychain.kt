package music.discovery.credential

import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

private const val SERVICE = "io.github.roman-n1.music-discovery.credentials"
private const val SUCCESS = 0
private const val NOT_FOUND = -25300
private const val INTERACTION_NOT_ALLOWED = -25308
private const val AUTH_FAILED = -25293

internal class MacKeychain(
    private val service: String = SERVICE,
    private val scope: KeychainScope = KeychainScope.Default,
) : CredentialStore {
    private val calls by lazy { KeychainCalls() }

    override suspend fun put(
        reference: CredentialRef,
        secret: CredentialMaterial,
    ): VaultChange =
        onKeychain({ it }) { calls, handle ->
            secret.withBytes { bytes -> calls.put(handle, service, reference.value, bytes).change() }
        }

    override suspend fun read(reference: CredentialRef): VaultRead =
        onKeychain(VaultChange::readFailure) { calls, handle ->
            val output = PointerByReference()
            val status = calls.read(handle, service, reference.value, output)
            val changed = status.change()
            if (changed == VaultChange.Done) keychainMaterial(output.value) else changed.readFailure()
        }

    override suspend fun remove(reference: CredentialRef): VaultChange =
        onKeychain({ it }) { calls, handle ->
            calls.delete(handle, service, reference.value).change()
        }

    private suspend fun <T> onKeychain(
        failure: (VaultChange) -> T,
        run: (KeychainCalls, Pointer) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            val unavailable = VaultChange.Unavailable
            if (!Platform.isMac()) return@withContext failure(unavailable)
            try {
                val ref = PointerByReference()
                val status = calls.open(scope, ref)
                when (val changed = status.change()) {
                    VaultChange.Done -> {
                        val handle = ref.value ?: return@withContext failure(unavailable)
                        try {
                            run(calls, handle)
                        } finally {
                            CFTypeRef(handle).release()
                        }
                    }

                    else -> {
                        failure(changed)
                    }
                }
            } catch (_: LinkageError) {
                failure(unavailable)
            }
        }
}

internal sealed interface KeychainScope {
    data object Default : KeychainScope

    data class File(
        val path: Path,
    ) : KeychainScope
}

private fun Int.change(): VaultChange =
    when (this) {
        SUCCESS -> VaultChange.Done
        NOT_FOUND -> VaultChange.Missing
        INTERACTION_NOT_ALLOWED, AUTH_FAILED -> VaultChange.Locked
        else -> VaultChange.Unavailable
    }

private fun VaultChange.readFailure(): VaultRead =
    when (this) {
        VaultChange.Locked -> VaultRead.Locked
        VaultChange.Missing -> VaultRead.Missing
        VaultChange.Done, VaultChange.Unavailable -> VaultRead.Unavailable
    }
