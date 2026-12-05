package music.discovery.persistence

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

@Entity(tableName = "award_run_input")
internal data class AwardRunRow(
    @PrimaryKey val id: Int = 0,
    val payload: String,
)

@Dao
internal interface AwardRunDao {
    @Upsert
    suspend fun remember(row: AwardRunRow)

    @Query("SELECT * FROM award_run_input WHERE id = 0")
    suspend fun previous(): AwardRunRow?
}
