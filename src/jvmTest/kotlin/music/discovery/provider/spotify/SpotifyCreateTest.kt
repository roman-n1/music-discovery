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
import kotlin.test.assertNotNull

private const val FIXTURE_NAME = "Example Album Selections"
private const val FIXTURE_PLAYLIST = "1234567890123456789012"
private val key = CreatePlaylistKey("fixture-account-id", requireNotNull(NewPlaylistName.parse(FIXTURE_NAME)))

class SpotifyCreateTest {
    @Test
    fun aTimedOutCreateIsNotRepeatedAfterOpeningTheDatabaseAgain() =
        runTest {
            val fixture = CreateFixture(loseReply = true)
            withProvider(fixture) { path, provider ->
                val uncertain = CreatePlaylistResult.Recorded(CreatePlaylistOutcome.InDoubt)
                openLibrary(path).use { room ->
                    val create = SpotifyCreateCoordinator(room.createJournal, provider)
                    assertEquals(CreatePlaylistResult.NoRecord, create.inspect(key))
                    assertEquals(0, fixture.posts)
                    assertEquals(uncertain, create.approve(key))
                }
                openLibrary(path).use { reopened ->
                    val create = SpotifyCreateCoordinator(reopened.createJournal, provider)
                    assertEquals(uncertain, create.inspect(key))
                    assertEquals(uncertain, create.approve(key))
                    assertEquals(1, fixture.posts)
                }
            }
        }

    @Test
    fun confirmedCreationIsRecoveredWithoutAnotherWriteAndNoPublicFlagWasSent() =
        runTest {
            val fixture = CreateFixture(loseReply = false)
            withProvider(fixture) { path, provider ->
                val recorded = CreatePlaylistResult.Recorded(CreatePlaylistOutcome.Created(FIXTURE_PLAYLIST))
                openLibrary(path).use { room ->
                    assertEquals(recorded, SpotifyCreateCoordinator(room.createJournal, provider).approve(key))
                }
                openLibrary(path).use { room ->
                    assertEquals(recorded, SpotifyCreateCoordinator(room.createJournal, provider).inspect(key))
                    assertEquals(recorded, SpotifyCreateCoordinator(room.createJournal, provider).approve(key))
                }
                assertEquals(1, fixture.posts)
            }
        }
}

private class CreateFixture(
    loseReply: Boolean,
) {
    var posts = 0
        private set

    val engine =
        MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/v1/me/playlists", request.url.encodedPath)
            val content = assertIs<OutgoingContent.ByteArrayContent>(request.body)
            val requestBody = assertNotNull(content.bytes().decodeToString().decodeSpotify<SpotifyNewPlaylistBody>())
            val expected = SpotifyNewPlaylistBody(FIXTURE_NAME, publicPlaylist = false, collaborative = false)
            assertEquals(expected, requestBody)
            posts++
            if (loseReply) throw IOException("Fixture: created but response was lost")
            respond(
                """
                {"id":"$FIXTURE_PLAYLIST","name":"$FIXTURE_NAME","public":false,"collaborative":false}
                """.trimIndent(),
                HttpStatusCode.Created,
            )
        }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withProvider(
    fixture: CreateFixture,
    test: suspend (Path, SpotifyCreateHttp) -> Unit,
) {
    val directory = createTempDirectory()
    try {
        fixture.engine.use { engine ->
            CredentialMaterial("fixture-token".encodeToByteArray()).use { credential ->
                SpotifyCreateHttp(engine, credential).use { test(directory.resolve("library.sqlite"), it) }
            }
        }
    } finally {
        directory.deleteRecursively()
    }
}
