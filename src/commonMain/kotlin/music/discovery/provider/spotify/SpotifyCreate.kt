package music.discovery.provider.spotify

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.jvm.JvmInline

private const val MAX_NEW_NAME = 100

@JvmInline
internal value class NewPlaylistName private constructor(
    val value: String,
) {
    companion object {
        fun parse(text: String): NewPlaylistName? {
            val name = text.trim()
            val valid = name.length in 1..MAX_NEW_NAME && name.none(Char::isISOControl)
            return name.takeIf { valid }?.let(::NewPlaylistName)
        }
    }
}

internal data class CreatePlaylistKey(
    val account: String,
    val name: NewPlaylistName,
) {
    init {
        require(account.isNotBlank())
    }
}

internal enum class PlaylistDenial { Authorization, Permission, Limit, Invalid }

internal sealed interface CreatePlaylistOutcome {
    /** Reserved with no conclusive result; can also mean the process stopped before sending. */
    data object InDoubt : CreatePlaylistOutcome

    data class Created(
        val playlistId: String,
    ) : CreatePlaylistOutcome {
        init {
            require(validPlaylistId(playlistId))
        }
    }

    data class Denied(
        val reason: PlaylistDenial,
    ) : CreatePlaylistOutcome
}

internal sealed interface CreatePlaylistResult {
    data object NoRecord : CreatePlaylistResult

    data object Unavailable : CreatePlaylistResult

    data class Recorded(
        val outcome: CreatePlaylistOutcome,
    ) : CreatePlaylistResult
}

/** Only the caller that reserves a previously absent key may attempt the POST. */
internal interface CreatePlaylistJournal {
    suspend fun inspect(key: CreatePlaylistKey): CreatePlaylistResult

    suspend fun reserve(key: CreatePlaylistKey): Boolean

    suspend fun settle(
        key: CreatePlaylistKey,
        outcome: CreatePlaylistOutcome,
    ): Boolean
}

internal fun interface CreatePlaylistTransport {
    suspend fun create(name: NewPlaylistName): CreatePlaylistOutcome
}

/** Call only after the user has approved the exact name and account's Spotify session. */
internal class SpotifyCreateCoordinator(
    private val journal: CreatePlaylistJournal,
    private val provider: CreatePlaylistTransport,
) {
    suspend fun inspect(key: CreatePlaylistKey): CreatePlaylistResult = journal.inspect(key)

    suspend fun approve(key: CreatePlaylistKey): CreatePlaylistResult {
        currentCoroutineContext().ensureActive()
        return if (journal.reserve(key)) {
            createOnce(key)
        } else {
            journal.inspect(key)
        }
    }

    private suspend fun createOnce(key: CreatePlaylistKey): CreatePlaylistResult {
        currentCoroutineContext().ensureActive()
        val receipt = provider.create(key.name)
        return if (receipt == CreatePlaylistOutcome.InDoubt || journal.settle(key, receipt)) {
            CreatePlaylistResult.Recorded(receipt)
        } else {
            // A successful remote response is not reported as final unless it can be recovered locally.
            journal.inspect(key)
        }
    }
}
