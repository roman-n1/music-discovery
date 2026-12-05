package music.discovery.persistence

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import music.discovery.provider.spotify.CreatePlaylistJournal
import music.discovery.provider.spotify.CreatePlaylistKey
import music.discovery.provider.spotify.CreatePlaylistOutcome
import music.discovery.provider.spotify.CreatePlaylistResult
import music.discovery.provider.spotify.PlaylistDenial
import music.discovery.provider.spotify.validPlaylistId

@Entity(tableName = "spotify_create_jobs", primaryKeys = ["account", "name"])
internal data class SpotifyCreateRow(
    val account: String,
    val name: String,
    val state: String,
    val evidence: String?,
)

@Dao
internal interface SpotifyCreateDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun reserve(row: SpotifyCreateRow): Long

    @Query("SELECT * FROM spotify_create_jobs WHERE account = :account AND name = :name")
    suspend fun inspect(
        account: String,
        name: String,
    ): SpotifyCreateRow?

    @Query(
        """
        UPDATE spotify_create_jobs SET state = :state, evidence = :evidence
        WHERE account = :account AND name = :name AND state = 'pending'
        """,
    )
    suspend fun settle(
        account: String,
        name: String,
        state: String,
        evidence: String?,
    ): Int
}

private const val PENDING = "pending"
private const val CREATED = "created"
private const val DENIED = "denied"

internal class RoomCreatePlaylistJournal(
    private val dao: SpotifyCreateDao,
) : CreatePlaylistJournal {
    override suspend fun inspect(key: CreatePlaylistKey): CreatePlaylistResult {
        val row = dao.inspect(key.account, key.name.value)
        return if (row == null) CreatePlaylistResult.NoRecord else row.result()
    }

    override suspend fun reserve(key: CreatePlaylistKey): Boolean =
        dao.reserve(SpotifyCreateRow(key.account, key.name.value, PENDING, null)) != -1L

    override suspend fun settle(
        key: CreatePlaylistKey,
        outcome: CreatePlaylistOutcome,
    ): Boolean =
        when (outcome) {
            CreatePlaylistOutcome.InDoubt -> {
                false
            }

            is CreatePlaylistOutcome.Created -> {
                dao.settle(key.account, key.name.value, CREATED, outcome.playlistId) == 1
            }

            is CreatePlaylistOutcome.Denied -> {
                dao.settle(key.account, key.name.value, DENIED, outcome.reason.name) == 1
            }
        }
}

private fun SpotifyCreateRow.result(): CreatePlaylistResult {
    val state =
        when (state) {
            PENDING -> {
                CreatePlaylistOutcome.InDoubt.takeIf { evidence == null }
            }

            CREATED -> {
                evidence?.takeIf(::validPlaylistId)?.let { CreatePlaylistOutcome.Created(it) }
            }

            DENIED -> {
                PlaylistDenial.entries.firstOrNull { it.name == evidence }?.let { CreatePlaylistOutcome.Denied(it) }
            }

            else -> {
                null
            }
        }
    return state?.let { CreatePlaylistResult.Recorded(it) } ?: CreatePlaylistResult.Unavailable
}
