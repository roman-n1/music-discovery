package music.discovery.persistence

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import music.discovery.provider.lastfmimport.Reservation
import music.discovery.provider.lastfmimport.TransferJournal
import java.nio.file.Path

@Entity(tableName = "last_fm_transfer")
internal data class TransferRow(
    @PrimaryKey val id: String,
    val accepted: Boolean,
)

@Dao
internal interface TransferDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun reserve(row: TransferRow): Long

    @Query("SELECT * FROM last_fm_transfer WHERE id = :id")
    suspend fun lookup(id: String): TransferRow?

    @Query("UPDATE last_fm_transfer SET accepted = 1 WHERE id = :id AND accepted = 0")
    suspend fun confirm(id: String)

    @Query("DELETE FROM last_fm_transfer WHERE id = :id AND accepted = 0")
    suspend fun deny(id: String)
}

@Database(entities = [TransferRow::class], version = 1)
internal abstract class LastFmTransferDatabase : RoomDatabase() {
    abstract fun writes(): TransferDao
}

internal class LastFmTransferStore(
    private val database: LastFmTransferDatabase,
) : AutoCloseable {
    val journal: TransferJournal = TransferRoomJournal(database.writes())

    override fun close() = database.close()
}

private class TransferRoomJournal(
    private val dao: TransferDao,
) : TransferJournal {
    override suspend fun claim(id: String): Reservation =
        if (dao.reserve(TransferRow(id, false)) != -1L) {
            Reservation.Claimed
        } else if (dao.lookup(id)?.accepted == true) {
            Reservation.Accepted
        } else {
            Reservation.Uncertain
        }

    override suspend fun accepted(id: String) = dao.confirm(id)

    override suspend fun rejected(id: String) = dao.deny(id)
}

internal fun openLastFmTransfer(path: Path): LastFmTransferStore {
    val absolute = path.toAbsolutePath()
    createLibraryDirectory(absolute.parent)
    val database =
        Room
            .databaseBuilder<LastFmTransferDatabase>(absolute.toString())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    return LastFmTransferStore(database)
}
