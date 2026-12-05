package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import music.discovery.credential.CredentialMaterial
import music.discovery.persistence.openLibrary
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PLAYLIST = "2222222222222222222222"
private const val ACCOUNT = "fixture-stable-account"
private val target = PlaylistTarget(ACCOUNT, PLAYLIST)
private val job = AppendJobId("mock-http-run")

class SpotifyDurableContractTest {
    @Test
    fun recovers347TracksThroughHttpAdapterAfterTheSecondPostLosesItsReply() =
        runTest {
            val desired =
                (1..347).map {
                    val id = it.toString().padStart(22, '0')
                    SpotifyTrackUri("spotify:track:$id")
                }
            val fixture = MutableSpotifyFixture()
            fixture.engine.use { engine ->
                CredentialMaterial("synthetic-token".encodeToByteArray()).use { token ->
                    SpotifyHttpTransport(engine, token).use { transport ->
                        inLibrary { path ->
                            val approved = AppendCheckpoint(target, emptyList(), desired, SnapshotVersion("v0"))
                            openLibrary(path).use { assertTrue(it.appendJobs.insert(job, approved)) }
                            appendInFourIterations(path, transport)
                            assertEquals(listOf(100, 100, 100, 47), fixture.batchSizes)
                            assertEquals(desired.map { it.value }, fixture.uris)
                        }
                    }
                }
            }
        }
}

private suspend fun appendInFourIterations(
    path: Path,
    transport: SpotifyHttpTransport,
) {
    repeat(4) { index ->
        val receipt = if (index == 1) WriteReceipt.Uncertain else WriteReceipt.Acknowledged
        assertEquals(AppendStep.AwaitingReadBack(receipt), step(path, transport))
        val afterRestart = assertIs<AppendStep.Observed>(step(path, transport))
        assertIs<AppendDecision.PersistConfirmed>(afterRestart.decision)
    }
    assertEquals(AppendStep.Observed(AppendDecision.VerifiedComplete), step(path, transport))
}

private suspend fun step(
    path: Path,
    transport: AppendTransport,
): AppendStep = openLibrary(path).use { AppendWorker(it.appendJobs, transport, it.appendGuard).step(job) }

private class MutableSpotifyFixture {
    val uris = mutableListOf<String>()
    val batchSizes = mutableListOf<Int>()

    val engine =
        MockEngine { request ->
            when {
                request.method == HttpMethod.Post -> {
                    assertEquals("/v1/playlists/$PLAYLIST/items", request.url.encodedPath)
                    val content = assertIs<OutgoingContent.ByteArrayContent>(request.body)
                    val wire = requireNotNull(content.bytes().decodeToString().decodeSpotify<SpotifyAppendBody>())
                    batchSizes += wire.uris.size
                    uris += wire.uris
                    if (batchSizes.size == 2) throw IOException("Fixture: remote committed before the reply was lost")
                    respond("""{"snapshot_id":"v${batchSizes.size}"}""", HttpStatusCode.Created)
                }

                request.url.encodedPath == "/v1/me" -> {
                    respond("""{"account_id":"$ACCOUNT","id":"unrelated-display-id"}""")
                }

                request.url.encodedPath == "/v1/playlists/$PLAYLIST" -> {
                    respond("""{"id":"$PLAYLIST","snapshot_id":"v${batchSizes.size}"}""")
                }

                else -> {
                    assertEquals("/v1/playlists/$PLAYLIST/items", request.url.encodedPath)
                    val offset = requireNotNull(request.url.parameters["offset"]).toInt()
                    respond(page(offset))
                }
            }
        }

    private fun page(offset: Int): String {
        val tracks = uris.drop(offset).take(50)
        val next = if (offset + tracks.size < uris.size) "\"https://api.spotify.com/next\"" else "null"
        val items = tracks.joinToString { """{"is_local":false,"item":{"type":"track","uri":"$it"}}""" }
        return """{"offset":$offset,"total":${uris.size},"next":$next,"items":[$items]}"""
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun inLibrary(work: suspend (Path) -> Unit) {
    val temporary = createTempDirectory()
    try {
        work(temporary.resolve("spotify-test.sqlite"))
    } finally {
        temporary.deleteRecursively()
    }
}
