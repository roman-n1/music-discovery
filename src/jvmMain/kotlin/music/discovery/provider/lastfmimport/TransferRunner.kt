package music.discovery.provider.lastfmimport

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

internal data class TransferReview(
    val plan: TransferPlan,
    val present: Int,
)

internal suspend fun reviewTransfer(
    plan: TransferPlan,
    now: Instant,
    lookup: suspend (Instant, Instant, Int) -> TransferReply<DestinationPage>,
): TransferReply<TransferReview> {
    val firstPlay =
        plan.plays.map(TransferPlay::start).minOrNull()
            ?: return TransferReply.Ready(TransferReview(plan, 0))
    return when (val remote = readDestination(firstPlay.minusSeconds(1), now, lookup)) {
        is TransferReply.Failed -> {
            remote
        }

        is TransferReply.Ready -> {
            val missing =
                plan.plays.filterNot {
                    DestinationPlay(it.track.identity(), it.start.epochSecond) in remote.value
                }
            TransferReply.Ready(TransferReview(plan.copy(plays = missing), plan.plays.size - missing.size))
        }
    }
}

private suspend fun readDestination(
    from: Instant,
    to: Instant,
    lookup: suspend (Instant, Instant, Int) -> TransferReply<DestinationPage>,
): TransferReply<Set<DestinationPlay>> =
    when (val initial = lookup(from, to, 1)) {
        is TransferReply.Failed -> initial
        is TransferReply.Ready -> continueReading(initial.value) { page -> lookup(from, to, page) }
    }

private suspend fun continueReading(
    first: DestinationPage,
    next: suspend (Int) -> TransferReply<DestinationPage>,
): TransferReply<Set<DestinationPlay>> {
    if (first.pages > MAX_PAGES) return TransferReply.Failed(TransferError.Unknown)
    val rows = first.plays.toMutableList()
    var failed: TransferReply.Failed? = null
    for (page in 2..first.pages) {
        val result = next(page)
        if (result is TransferReply.Ready && result.value.matches(first)) {
            rows += result.value.plays
        } else {
            failed = result as? TransferReply.Failed ?: TransferReply.Failed(TransferError.Unknown)
            break
        }
    }
    val valid =
        if (rows.size == first.count) {
            TransferReply.Ready(rows.toSet())
        } else {
            TransferReply.Failed(TransferError.Unknown)
        }
    return failed ?: valid
}

private fun DestinationPage.matches(other: DestinationPage): Boolean = count == other.count && pages == other.pages

internal enum class Reservation { Claimed, Accepted, Uncertain }

internal interface TransferJournal {
    suspend fun claim(id: String): Reservation

    suspend fun accepted(id: String)

    suspend fun rejected(id: String)
}

internal data class TransferTotals(
    val written: Int = 0,
    val already: Int = 0,
    val uncertain: Int = 0,
    val skipped: Int = 0,
)

internal sealed interface TransferRun {
    data class Complete(
        val totals: TransferTotals,
    ) : TransferRun

    data class Interrupted(
        val totals: TransferTotals,
        val error: TransferError,
    ) : TransferRun
}

internal class TransferRunner(
    private val journal: TransferJournal,
    private val now: () -> Instant,
    private val pace: suspend () -> Unit,
) {
    suspend fun execute(
        account: String,
        review: TransferReview,
        transmit: suspend (TransferWrite) -> TransferReply<Unit>,
    ): TransferRun {
        val actions = review.plan.plays.map(TransferWrite::Play) + review.plan.likes.map(TransferWrite::Like)
        var totals = TransferTotals(already = review.present)
        for (action in actions) {
            when (val written = post(account, action, transmit)) {
                WriteOutcome.Added -> {
                    totals = totals.copy(written = totals.written + 1)
                }

                WriteOutcome.Existing -> {
                    totals = totals.copy(already = totals.already + 1)
                }

                WriteOutcome.Uncertain -> {
                    totals = totals.copy(uncertain = totals.uncertain + 1)
                }

                WriteOutcome.Skipped -> {
                    totals = totals.copy(skipped = totals.skipped + 1)
                }

                is WriteOutcome.Halt -> {
                    val affected =
                        if (written.reason == TransferError.Unknown) {
                            totals.copy(uncertain = totals.uncertain + 1)
                        } else {
                            totals
                        }
                    return TransferRun.Interrupted(affected, written.reason)
                }
            }
        }
        return TransferRun.Complete(totals)
    }

    private suspend fun post(
        account: String,
        action: TransferWrite,
        transmit: suspend (TransferWrite) -> TransferReply<Unit>,
    ): WriteOutcome {
        pace()
        if (action is TransferWrite.Play && !action.play.start.inTransferWindow(now())) return WriteOutcome.Skipped
        val id = action.fingerprint(account)
        return when (journal.claim(id)) {
            Reservation.Accepted -> {
                WriteOutcome.Existing
            }

            Reservation.Uncertain -> {
                WriteOutcome.Uncertain
            }

            Reservation.Claimed -> {
                when (val response = transmit(action)) {
                    is TransferReply.Ready -> {
                        journal.accepted(id)
                        WriteOutcome.Added
                    }

                    is TransferReply.Failed -> {
                        onFailure(id, response.error)
                    }
                }
            }
        }
    }

    private suspend fun onFailure(
        id: String,
        reason: TransferError,
    ): WriteOutcome {
        if (reason != TransferError.Unknown) journal.rejected(id)
        return if (reason == TransferError.Rejected) WriteOutcome.Skipped else WriteOutcome.Halt(reason)
    }
}

internal sealed interface TransferWrite {
    data class Play(
        val play: TransferPlay,
    ) : TransferWrite

    data class Like(
        val track: TransferTrack,
    ) : TransferWrite
}

private sealed interface WriteOutcome {
    data object Added : WriteOutcome

    data object Existing : WriteOutcome

    data object Uncertain : WriteOutcome

    data object Skipped : WriteOutcome

    data class Halt(
        val reason: TransferError,
    ) : WriteOutcome
}

private fun TransferWrite.fingerprint(account: String): String {
    val fields =
        when (this) {
            is TransferWrite.Like -> {
                listOf(account, "love", track.artist, track.title)
            }

            is TransferWrite.Play -> {
                listOf(account, "scrobble", play.track.artist, play.track.title, play.start.epochSecond.toString())
            }
        }
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in fields) {
        val bytes = field.trim().lowercase().encodeToByteArray()
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return HexFormat.of().formatHex(digest.digest())
}

private const val MAX_PAGES = 100
