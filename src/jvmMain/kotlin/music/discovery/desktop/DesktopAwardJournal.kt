package music.discovery.desktop

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.awards.AwardInputRead
import music.discovery.awards.AwardInputWrite
import music.discovery.awards.AwardRunInput
import music.discovery.awards.AwardRunJournal
import music.discovery.persistence.openLibrary
import java.io.IOException
import java.nio.file.Path

internal class DesktopAwardJournal(
    private val path: Path,
) : AwardRunJournal {
    override suspend fun previous(): AwardInputRead = withJournal(AwardInputRead.Unavailable) { it.previous() }

    override suspend fun remember(input: AwardRunInput): AwardInputWrite {
        val unavailable = AwardInputWrite.Unavailable
        return withJournal(unavailable) { it.remember(input) }
    }

    private suspend fun <T> withJournal(
        unavailable: T,
        work: suspend (AwardRunJournal) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(path).use { work(it.awardJournal) }
            } catch (_: IOException) {
                unavailable
            } catch (_: SQLiteException) {
                unavailable
            }
        }
}
