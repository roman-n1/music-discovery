package music.discovery.provider.lastfmimport

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import music.discovery.persistence.openLastFmTransfer
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TransferPlanTest {
    private val now = Instant.parse("2026-12-06T10:00:00Z")
    private val track = TransferTrack("Artist", "Track")

    @Test
    fun archivesExcludePrivateAndOldPlaysAndKeepSavedTracks() {
        val draft = SpotifyArchiveDraft()
        draft.addLibrary(
            """{"tracks":[{"artist":"Artist","track":"Track","uri":"spotify:track:a"},
            {"artist":" artist ","track":"track","uri":"spotify:track:a"},
            {"artist":"Artist","track":"Episode","uri":"spotify:episode:x"}]}""",
        )
        val play =
            """
            {"ts":"2026-12-06T09:00:00Z","ms_played":55000,"reason_end":"trackdone","incognito_mode":false,
            "master_metadata_album_artist_name":"Artist",
            "master_metadata_track_name":"Track","spotify_track_uri":"spotify:track:a"}
            """.trimIndent()
        val old = play.replace("2026-12-06", "2026-11-01")
        val privateRow = play.replace("\"incognito_mode\":false", "\"incognito_mode\":true")
        draft.addHistory("[$old,$play,$privateRow,$play]")

        val plan = draft.preview(now)
        assertEquals(listOf(track), plan.likes)
        assertEquals(listOf(TransferPlay(track, Instant.parse("2026-12-06T08:59:05Z"))), plan.plays)
        assertEquals(5, plan.excluded)
    }

    @Test
    fun reviewMatchesAnExactHistoryPlayButKeepsOtherVersions() =
        runTest {
            val played = TransferPlay(track, now.minusSeconds(1))
            val other = TransferPlay(TransferTrack("Artist", "Track (Live)"), now)
            val plan = TransferPlan(listOf(track), listOf(played, other), 0)
            val checked =
                reviewTransfer(plan, now) { from, to, page ->
                    val recorded = DestinationPlay(track.identity(), played.start.epochSecond)
                    val items = if (page == 1) listOf(recorded) else emptyList()
                    assertEquals(played.start.minusSeconds(1), from)
                    assertEquals(now, to)
                    TransferReply.Ready(DestinationPage(1, 2, items))
                }
            val value = assertIs<TransferReply.Ready<TransferReview>>(checked).value
            assertEquals(listOf(other), value.plan.plays)
            assertEquals(1, value.present)
        }

    @Test
    fun journalDoesNotRepeatAnUnconfirmedWriteAfterReopening() =
        runTest {
            val folder = Files.createTempDirectory("journal-test")
            try {
                val db = folder.resolve("transfers.sqlite")
                val review = TransferReview(TransferPlan(listOf(track), listOf(TransferPlay(track, now)), 0), 0)
                openLastFmTransfer(db).use { store ->
                    val runner = TransferRunner(store.journal, { now }) {}
                    val result =
                        runner.execute("example", review) {
                            assertIs<TransferWrite.Play>(it)
                            TransferReply.Failed(TransferError.Unknown)
                        }
                    assertEquals(
                        TransferRun.Interrupted(TransferTotals(uncertain = 1), TransferError.Unknown),
                        result,
                    )
                }
                openLastFmTransfer(db).use { store ->
                    val runner = TransferRunner(store.journal, { now }) {}
                    val result =
                        runner.execute("example", review) {
                            assertIs<TransferWrite.Like>(it)
                            TransferReply.Ready(Unit)
                        }
                    assertEquals(TransferRun.Complete(TransferTotals(written = 1, uncertain = 1)), result)
                }
            } finally {
                folder.toFile().deleteRecursively()
            }
        }

    @Test
    fun desktopLoginUsesTheTokenAndSignedSessionForTheRightAccount() =
        runTest {
            val replies =
                ArrayDeque(
                    listOf(
                        """<lfm status="ok"><token>fixtureToken</token></lfm>""",
                        """<lfm status="ok"><session><name>account</name><key>fixtureSession</key></session></lfm>""",
                    ),
                )
            val key = TransferKey("mockKey", "mockSecret")
            val engine =
                MockEngine { request ->
                    if (replies.size == 2) {
                        assertEquals("auth.getToken", request.url.parameters["method"])
                        assertEquals(null, request.url.parameters["api_sig"])
                    } else {
                        val signature =
                            sign(
                                mapOf("method" to "auth.getSession", "token" to "fixtureToken", "api_key" to key.key),
                                key.secret,
                            )
                        assertEquals(signature, request.url.parameters["api_sig"])
                    }
                    respond(replies.removeFirst())
                }
            LastFmTransferApi(engine, key).use { api ->
                assertEquals(TransferReply.Ready("fixtureToken"), api.token())
                val session = assertIs<TransferReply.Ready<TransferSession>>(api.session("fixtureToken")).value
                assertEquals("account", session.account)
            }
        }

    @Test
    fun distinguishesProAndRequiresAnExplicitScrobbleAcknowledgement() =
        runTest {
            val pro = """<lfm status="failed"><error code="33">Pro required</error></lfm>"""
            val answers =
                ArrayDeque(
                    listOf(
                        HttpStatusCode.Forbidden to pro,
                        HttpStatusCode.OK to """<lfm status="ok"/>""",
                        HttpStatusCode.OK to """<lfm status="ok"/>""",
                    ),
                )
            val engine =
                MockEngine {
                    assertEquals("ws.audioscrobbler.com", it.url.host)
                    assertEquals(null, it.url.parameters["sk"])
                    val (status, body) = answers.removeFirst()
                    respond(body, status)
                }
            LastFmTransferApi(engine, TransferKey("mockKey", "mockSecret")).use { api ->
                val session = TransferSession("mockAccount", "mockSession")
                assertEquals(TransferReply.Failed(TransferError.Pro), api.love(session, track))
                val unknown = TransferReply.Failed(TransferError.Unknown)
                assertEquals(unknown, api.scrobble(session, TransferPlay(track, now)))
                assertEquals(TransferReply.Ready(Unit), api.love(session, track))
            }
        }
}
