package music.discovery.provider.lastfmimport

import kotlinx.coroutines.test.runTest
import music.discovery.persistence.openLastFmTransfer
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TransferBoundaryTest {
    private val now = Instant.parse("2026-12-06T10:00:00Z")
    private val track = TransferTrack("Artist", "Track")

    @Test
    fun acceptsExactDurationBoundsAndRejectsSkippedAndFutureRows() {
        val draft = SpotifyArchiveDraft()
        val samples =
            listOf(
                history(now, 30_001),
                history(now.minusSeconds(1), 30_000),
                history(now.minusSeconds(2), 240_000, skipped = true),
                history(now.minusSeconds(3), 239_999, skipped = true),
                history(now.minusSeconds(4), 86_400_000),
                history(now.minusSeconds(5), 86_400_001),
                history(now.minusSeconds(6), 50_000, podcast = true),
                history(now.plusSeconds(1), 50_000),
            )
        draft.addHistory(samples.joinToString(",", "[", "]"))
        val expected = listOf(now.minusSeconds(86_404), now.minusSeconds(242), now.minusMillis(30_001))
        val plan = draft.preview(now)
        assertEquals(expected, plan.plays.map(TransferPlay::start))
        assertEquals(5, plan.excluded)
    }

    @Test
    fun validatesExactArchiveRowLimit() {
        val draft = SpotifyArchiveDraft(maxRows = 2)
        draft.addLibrary("""{"tracks":[{}]}""")
        draft.addHistory("[{}]")
        assertEquals(2, draft.preview(now).excluded)
        assertFailsWith<IllegalArgumentException> { draft.addHistory("[{}]") }
    }

    @Test
    fun reviewReadsOnlyTheExactPagesItCanVerifyAndPropagatesRefusal() =
        runTest {
            val plan = TransferPlan(emptyList(), listOf(TransferPlay(track, now)), 0)
            var pages = 0
            val complete =
                reviewTransfer(plan, now) { _, _, page ->
                    pages += 1
                    assertEquals(pages, page)
                    TransferReply.Ready(DestinationPage(0, 100, emptyList()))
                }
            assertEquals(100, pages)
            assertEquals(TransferReply.Ready(TransferReview(plan, 0)), complete)
            val refused = TransferReply.Failed(TransferError.Pro)
            assertEquals(refused, reviewTransfer(plan, now) { _, _, _ -> refused })
            val more =
                reviewTransfer(plan, now) { _, _, page ->
                    assertEquals(1, page)
                    TransferReply.Ready(DestinationPage(0, 101, emptyList()))
                }
            assertEquals(TransferReply.Failed(TransferError.Unknown), more)
            val changed =
                reviewTransfer(plan, now) { _, _, page ->
                    TransferReply.Ready(DestinationPage(page, 2, emptyList()))
                }
            assertEquals(TransferReply.Failed(TransferError.Unknown), changed)
        }

    @Test
    fun secondPageMustBeReadAndItsTotalsMustAgreeEvenWhenAllRowsArePresent() =
        runTest {
            val play = TransferPlay(track, now)
            val plan = TransferPlan(emptyList(), listOf(play), 0)
            val row = DestinationPlay(track.identity(), now.epochSecond)
            val first = TransferReply.Ready(DestinationPage(1, 2, emptyList()))
            val correct =
                reviewTransfer(plan, now) { _, _, page ->
                    if (page == 1) first else TransferReply.Ready(DestinationPage(1, 2, listOf(row)))
                }
            assertEquals(TransferReply.Ready(TransferReview(plan.copy(plays = emptyList()), 1)), correct)
            val mismatched =
                reviewTransfer(plan, now) { _, _, page ->
                    if (page == 1) first else TransferReply.Ready(DestinationPage(2, 2, listOf(row)))
                }
            assertEquals(TransferReply.Failed(TransferError.Unknown), mismatched)
            val refused =
                reviewTransfer(plan, now) { _, _, page ->
                    if (page == 1) {
                        TransferReply.Ready(DestinationPage(1, 2, listOf(row)))
                    } else {
                        TransferReply.Failed(TransferError.Limited)
                    }
                }
            assertEquals(TransferReply.Failed(TransferError.Limited), refused)
        }

    @Test
    fun likesOnlyAndSinglePageHaveNoUnnecessaryReads() =
        runTest {
            val likes = TransferPlan(listOf(track), emptyList(), 0)
            assertEquals(
                TransferReply.Ready(TransferReview(likes, 0)),
                reviewTransfer(likes, now) { _, _, _ -> error("likes-only preview must not read history") },
            )
            val history = likes.copy(plays = listOf(TransferPlay(track, now)))
            val complete =
                reviewTransfer(history, now) { _, _, page ->
                    assertEquals(1, page)
                    TransferReply.Ready(DestinationPage(0, 1, emptyList()))
                }
            assertEquals(TransferReply.Ready(TransferReview(history, 0)), complete)
        }

    @Test
    fun journalKeysKeepAccountsSeparateAndDoNotConcatenateFieldIdentities() =
        runTest {
            val folder = Files.createTempDirectory("transfer-journal")
            try {
                openLastFmTransfer(folder.resolve("store.sqlite")).use { store ->
                    val runner = TransferRunner(store.journal, { now }) {}
                    val likes = listOf(TransferTrack("AB", "C"), TransferTrack("A", "BC"))
                    val plays = listOf(TransferPlay(track, now.minusSeconds(1_300_000)))
                    val plan = TransferReview(TransferPlan(likes, plays, 0), 0)

                    suspend fun send(account: String) = runner.execute(account, plan) { TransferReply.Ready(Unit) }
                    assertEquals(TransferRun.Complete(TransferTotals(written = 2, skipped = 1)), send("a"))
                    assertEquals(TransferRun.Complete(TransferTotals(already = 2, skipped = 1)), send("a"))
                    assertEquals(TransferRun.Complete(TransferTotals(written = 2, skipped = 1)), send("b"))
                }
            } finally {
                folder.toFile().deleteRecursively()
            }
        }

    @Test
    fun aDefiniteRateRefusalCanBeRetriedWithoutCountingItAsAnUncertainWrite() =
        runTest {
            val folder = Files.createTempDirectory("transfer-rate-test")
            try {
                openLastFmTransfer(folder.resolve("store.sqlite")).use { store ->
                    val runner = TransferRunner(store.journal, { now }) {}
                    val review = TransferReview(TransferPlan(listOf(track), emptyList(), 0), 0)
                    val limited = runner.execute("account", review) { TransferReply.Failed(TransferError.Limited) }
                    assertEquals(TransferRun.Interrupted(TransferTotals(), TransferError.Limited), limited)
                    val next = runner.execute("account", review) { TransferReply.Ready(Unit) }
                    assertEquals(TransferRun.Complete(TransferTotals(written = 1)), next)
                }
            } finally {
                folder.toFile().deleteRecursively()
            }
        }

    private fun history(
        end: Instant,
        millis: Long,
        skipped: Boolean = false,
        podcast: Boolean = false,
    ): String {
        val episode = if (podcast) "\"spotify:episode:example\"" else "null"
        return """
            {"ts":"$end","ms_played":$millis,"reason_end":"trackdone","incognito_mode":false,"skipped":$skipped,
            "master_metadata_album_artist_name":"Artist","master_metadata_track_name":"Track",
            "spotify_track_uri":"spotify:track:a","spotify_episode_uri":$episode}
            """.trimIndent()
    }
}
