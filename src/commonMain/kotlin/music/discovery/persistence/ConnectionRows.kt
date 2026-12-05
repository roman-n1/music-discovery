package music.discovery.persistence

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

@Entity(tableName = "optional_connections", indices = [Index(value = ["reference"], unique = true)])
internal data class ConnectionRow(
    @PrimaryKey val provider: String,
    val reference: String,
)

@Dao
internal interface ConnectionsDao {
    @Query("SELECT * FROM optional_connections WHERE provider = :provider")
    suspend fun connection(provider: String): ConnectionRow?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ConnectionRow)

    @Transaction
    suspend fun reserve(row: ConnectionRow): ConnectionRow {
        insert(row)
        return requireNotNull(connection(row.provider)) { "Credential reference is already assigned" }
    }

    @Query("DELETE FROM optional_connections WHERE provider = :provider AND reference = :reference")
    suspend fun clear(
        provider: String,
        reference: String,
    )
}
