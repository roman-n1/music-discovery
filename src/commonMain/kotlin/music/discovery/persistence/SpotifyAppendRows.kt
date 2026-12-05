package music.discovery.persistence

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

@Entity(tableName = "spotify_append_jobs", indices = [Index(value = ["account", "playlist"], unique = true)])
internal data class SpotifyAppendRow(
    @PrimaryKey val id: String,
    val account: String,
    val playlist: String,
    val revision: Long,
    val payload: String,
)

@Dao
internal interface SpotifyAppendDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: SpotifyAppendRow): Long

    @Query("SELECT * FROM spotify_append_jobs WHERE id = :id")
    suspend fun get(id: String): SpotifyAppendRow?

    @Query(
        """
        UPDATE spotify_append_jobs SET revision = revision + 1, payload = :payload
        WHERE id = :id AND account = :account AND playlist = :playlist AND revision = :revision
        """,
    )
    suspend fun advance(
        id: String,
        account: String,
        playlist: String,
        revision: Long,
        payload: String,
    ): Int
}
