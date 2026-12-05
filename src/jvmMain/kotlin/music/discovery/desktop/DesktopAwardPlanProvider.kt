package music.discovery.desktop

import io.ktor.client.engine.HttpClientEngine
import music.discovery.Generator
import music.discovery.awards.AwardPlanProvider
import music.discovery.awards.AwardRunInput
import music.discovery.awards.AwardRunResult
import music.discovery.provider.LastFmAlbumPopularity
import music.discovery.provider.LastFmClient
import music.discovery.provider.LastFmEvidenceRepository
import java.time.Instant

internal class DesktopAwardPlanProvider(
    private val connections: LastFmConnections,
    private val engine: HttpClientEngine,
) : AwardPlanProvider {
    override suspend fun generate(input: AwardRunInput): AwardRunResult =
        connections.useActiveKey(LastFmKeyState::runFailure) { key ->
            val apiKey = key.withBytes { it.decodeToString() }
            LastFmClient(engine, apiKey) { Instant.now().toString() }.use { client ->
                val evidence = LastFmAlbumPopularity(LastFmEvidenceRepository(client))
                val plan = Generator.withAlbumEvidence({ input.snapshot }, evidence).generate(input.recipe)
                AwardRunResult.Ready(plan)
            }
        }
}

private fun LastFmKeyState.runFailure(): AwardRunResult =
    when (this) {
        LastFmKeyState.Missing -> AwardRunResult.MissingConnection
        LastFmKeyState.Locked -> AwardRunResult.LockedConnection
        LastFmKeyState.Unavailable -> AwardRunResult.Unavailable
    }
