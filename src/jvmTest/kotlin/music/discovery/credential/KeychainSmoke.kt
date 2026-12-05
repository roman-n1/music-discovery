package music.discovery.credential

import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import java.util.UUID

fun main(args: Array<String>) {
    require(args.isEmpty())
    runBlocking {
        val path = Path.of(requireNotNull(System.getenv("MUSIC_DISCOVERY_TEST_KEYCHAIN")))
        val scope = KeychainScope.File(path)
        val service = "music-discovery-ci.${UUID.randomUUID()}"
        val first = MacKeychain(service, scope)
        val reference = CredentialRef(UUID.randomUUID().toString())
        check(first.read(reference) == VaultRead.Missing)
        try {
            CredentialMaterial(byteArrayOf(1, 2, 3)).use { check(first.put(reference, it) == VaultChange.Done) }
            val reopened = MacKeychain(service, scope)
            reopened.expect(reference, byteArrayOf(1, 2, 3))
            val next = byteArrayOf(4, 5)
            CredentialMaterial(next).use { check(reopened.put(reference, it) == VaultChange.Done) }
            first.expect(reference, next)
            check(reopened.remove(reference) == VaultChange.Done)
            check(first.read(reference) == VaultRead.Missing)
        } finally {
            first.remove(reference)
        }
    }
    println("Keychain smoke passed: write, reopen, replace, remove")
}

private suspend fun MacKeychain.expect(
    reference: CredentialRef,
    expected: ByteArray,
) {
    val result = read(reference)
    check(result is VaultRead.Found)
    result.secret.use { material ->
        material.withBytes { check(it.contentEquals(expected)) }
    }
}
