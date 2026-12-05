package music.discovery.desktop

import io.ktor.client.engine.HttpClientEngine
import music.discovery.Recording
import music.discovery.RecordingId
import music.discovery.credential.CredentialMaterial
import music.discovery.provider.LastFmClient
import music.discovery.provider.LastFmRead
import java.time.Instant

internal class LastFmCredentialProbe(
    private val engine: HttpClientEngine,
) : LastFmCredentialTest {
    override suspend fun validate(secret: CredentialMaterial): LastFmStatus {
        val key = secret.withBytes { it.decodeToString() }
        val id = RecordingId("connection-check", "cher-believe")
        val probe = Recording(id, "Believe", "Cher", "Believe")
        return LastFmClient(engine, key) { Instant.now().toString() }.use { client ->
            when (client.observation(probe)) {
                is LastFmRead.Observed -> LastFmStatus.Verified
                LastFmRead.AuthenticationRequired -> LastFmStatus.Rejected
                else -> LastFmStatus.TestFailed
            }
        }
    }
}
