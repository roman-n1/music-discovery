package music.discovery.desktop

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.persistence.ReviewCheckpoint
import music.discovery.persistence.RoomLibraryStore
import music.discovery.persistence.Stored
import music.discovery.persistence.openLibrary
import java.io.IOException
import java.nio.file.Path
import java.util.Locale

internal interface DraftStore {
    suspend fun load(): DraftLoad

    suspend fun save(checkpoint: ReviewCheckpoint): DraftWrite

    suspend fun delete(): DraftWrite
}

internal sealed interface DraftLoad {
    data class Found(
        val checkpoint: ReviewCheckpoint,
    ) : DraftLoad

    data object Empty : DraftLoad

    data object Unavailable : DraftLoad

    data object Invalid : DraftLoad
}

internal enum class DraftWrite { Success, Unavailable }

internal class DesktopDraftStore(
    private val path: Path,
) : DraftStore {
    override suspend fun load(): DraftLoad =
        useLibrary(DraftLoad.Unavailable) { library ->
            when (val stored = library.review()) {
                is Stored.Present -> DraftLoad.Found(stored.value)
                Stored.Absent -> DraftLoad.Empty
                Stored.Invalid -> DraftLoad.Invalid
            }
        }

    override suspend fun save(checkpoint: ReviewCheckpoint): DraftWrite =
        useLibrary(DraftWrite.Unavailable) { library ->
            library.storeReview(checkpoint)
            DraftWrite.Success
        }

    override suspend fun delete(): DraftWrite =
        useLibrary(DraftWrite.Unavailable) { library ->
            library.clearReview()
            DraftWrite.Success
        }

    private suspend fun <T> useLibrary(
        unavailable: T,
        work: suspend (RoomLibraryStore) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            try {
                openLibrary(path).use { work(it) }
            } catch (_: IOException) {
                unavailable
            } catch (_: SQLiteException) {
                unavailable
            }
        }
}

internal fun desktopDatabasePath(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase(Locale.ROOT)
    val parent =
        when {
            os.startsWith("mac") -> home.resolve("Library/Application Support")
            os.startsWith("windows") -> envDirectory("LOCALAPPDATA", home.resolve("AppData/Local"))
            else -> envDirectory("XDG_DATA_HOME", home.resolve(".local/share"))
        }
    return parent.resolve("music-discovery/library.sqlite")
}

private fun envDirectory(
    name: String,
    fallback: Path,
): Path =
    System
        .getenv(name)
        ?.takeIf { it.isNotBlank() }
        ?.let { Path.of(it) }
        ?.takeIf { it.isAbsolute }
        ?: fallback
