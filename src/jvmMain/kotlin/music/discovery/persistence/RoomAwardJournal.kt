package music.discovery.persistence

import androidx.sqlite.SQLiteException
import music.discovery.awards.AwardInputRead
import music.discovery.awards.AwardInputWrite
import music.discovery.awards.AwardRunInput
import music.discovery.awards.AwardRunJournal
import music.discovery.recipeJson

internal class RoomAwardJournal(
    private val dao: AwardRunDao,
) : AwardRunJournal {
    override suspend fun previous(): AwardInputRead =
        try {
            val saved = dao.previous()
            if (saved == null) {
                AwardInputRead.Missing
            } else {
                AwardInputRead.Found(recipeJson.decodeFromString<AwardRunInput>(saved.payload))
            }
        } catch (_: IllegalArgumentException) {
            AwardInputRead.Unavailable
        } catch (_: SQLiteException) {
            AwardInputRead.Unavailable
        }

    override suspend fun remember(input: AwardRunInput): AwardInputWrite =
        try {
            dao.remember(AwardRunRow(payload = recipeJson.encodeToString(input)))
            AwardInputWrite.Saved
        } catch (_: SQLiteException) {
            AwardInputWrite.Unavailable
        }
}
