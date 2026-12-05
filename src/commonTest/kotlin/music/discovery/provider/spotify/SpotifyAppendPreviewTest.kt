package music.discovery.provider.spotify

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import music.discovery.credential.CredentialMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val ID = "0000000000000000000042"
private val existing = SpotifyTrackUri("spotify:track:0000000000000000000001")
private val new = SpotifyTrackUri("spotify:track:0000000000000000000002")
private val target = PlaylistTarget("fake-account", ID)

class SpotifyAppendPreviewTest {
    @Test
    fun explicitInputNeverDropsBadRowsSilentlyAndPreviewKeepsOrderWithoutDuplicates() {
        val malformed = "${existing.value}\nnot-a-uri\n${new.value}"
        assertEquals(AppendInputResult.InvalidTracks(listOf(2)), parseAppendInput(ID, malformed))
        val proposal = listOf(existing, new, new).joinToString("\n") { it.value }
        val input = assertIs<AppendInputResult.Valid>(parseAppendInput(ID, proposal))
        val snapshot = PlaylistRead.Complete(target, SnapshotVersion("fixture"), listOf(existing, existing))
        val proposed = assertIs<AppendPreview.Proposed>(previewAppend(input.input, snapshot))
        assertEquals(listOf(existing, existing), proposed.checkpoint.baseline)
        assertEquals(listOf(new), proposed.checkpoint.additions)
        assertEquals(PendingAppend.None, proposed.checkpoint.pending)
        assertEquals(1, proposed.alreadyPresent)
        assertEquals(1, proposed.duplicateRows)
    }

    @Test
    fun privateOnlyRejectsPublicOrUnknownPrivacyWithoutReadingItems() =
        runTest {
            for (public in listOf("true", "null")) {
                val requests = mutableListOf<String>()
                val engine =
                    MockEngine { call ->
                        assertEquals(HttpMethod.Get, call.method)
                        requests += call.url.encodedPath
                        when (call.url.encodedPath) {
                            "/v1/me" -> respond("""{"account_id":"fake-account"}""")
                            "/v1/playlists/$ID" -> respond("""{"id":"$ID","snapshot_id":"fixture","public":$public}""")
                            else -> error("Private-only preflight must stop before playlist items")
                        }
                    }
                engine.use {
                    CredentialMaterial("test-fixture".encodeToByteArray()).use { token ->
                        SpotifyHttpTransport(engine, token, privateOnly = true).use { client ->
                            assertEquals(PlaylistRead.Blocked(SpotifyProblem.Forbidden), client.read(target))
                        }
                    }
                }
                assertEquals(listOf("/v1/me", "/v1/playlists/$ID"), requests)
            }
        }
}
