package music.discovery.persistence

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Upsert

@Entity(tableName = "recipes")
internal data class RecipeRow(
    @PrimaryKey val id: String,
    val payload: String,
)

@Entity(tableName = "online_review")
internal data class ReviewRow(
    @PrimaryKey val id: Int = 0,
    val payload: String,
)

@Dao
internal interface LibraryDao {
    @Upsert
    suspend fun putRecipe(row: RecipeRow)

    @Query("SELECT * FROM recipes WHERE id = :id")
    suspend fun recipe(id: String): RecipeRow?

    @Upsert
    suspend fun putReview(row: ReviewRow)

    @Query("SELECT * FROM online_review WHERE id = 0")
    suspend fun review(): ReviewRow?

    @Query("DELETE FROM online_review")
    suspend fun clearReview()
}

@Database(
    entities = [
        RecipeRow::class,
        ReviewRow::class,
        ConnectionRow::class,
        SpotifyAppendRow::class,
        AwardRunRow::class,
        SpotifyCreateRow::class,
    ],
    version = 5,
)
@ConstructedBy(LibraryDatabaseConstructor::class)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    abstract fun connections(): ConnectionsDao

    abstract fun spotifyAppendJobs(): SpotifyAppendDao

    abstract fun awardJournal(): AwardRunDao

    abstract fun spotifyCreateJournal(): SpotifyCreateDao
}

internal expect object LibraryDatabaseConstructor : RoomDatabaseConstructor<LibraryDatabase> {
    override fun initialize(): LibraryDatabase
}
