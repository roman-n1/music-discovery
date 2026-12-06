package music.discovery.persistence

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import music.discovery.Recipe
import music.discovery.awards.AwardRunJournal
import music.discovery.credential.ConnectionMetadata
import music.discovery.provider.spotify.AppendGuard
import music.discovery.provider.spotify.AppendJobStore
import music.discovery.provider.spotify.CreatePlaylistJournal
import music.discovery.recipeJson
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

internal class RoomLibraryStore(
    private val database: LibraryDatabase,
    path: Path,
) : LibraryStore,
    AutoCloseable {
    private val dao = database.library()
    val connections: ConnectionMetadata = RoomConnectionMetadata(database.connections())
    val appendJobs: AppendJobStore = RoomAppendJobs(database.spotifyAppendJobs())
    val createJournal: CreatePlaylistJournal = RoomCreatePlaylistJournal(database.spotifyCreateJournal())
    val appendGuard: AppendGuard = FileAppendGuard(path)
    val awardJournal: AwardRunJournal = RoomAwardJournal(database.awardJournal())

    override suspend fun storeRecipe(
        id: RecipeId,
        recipe: Recipe,
    ) {
        dao.putRecipe(RecipeRow(id.value, recipeJson.encodeToString(recipe)))
    }

    override suspend fun recipe(id: RecipeId): Stored<Recipe> = decodeStored(dao.recipe(id.value)?.payload)

    override suspend fun storeReview(checkpoint: ReviewCheckpoint) {
        dao.putReview(ReviewRow(payload = recipeJson.encodeToString(checkpoint)))
    }

    override suspend fun review(): Stored<ReviewCheckpoint> = decodeStored(dao.review()?.payload)

    override suspend fun clearReview() = dao.clearReview()

    override fun close() = database.close()
}

internal fun openLibrary(path: Path): RoomLibraryStore {
    val absolute = path.toAbsolutePath()
    createLibraryDirectory(absolute.parent)
    val database =
        Room
            .databaseBuilder<LibraryDatabase>(absolute.toString())
            .addMigrations(
                LibraryMigrations.from1To2,
                LibraryMigrations.from2To3,
                LibraryMigrations.from3To4,
                LibraryMigrations.from4To5,
            ).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
    return RoomLibraryStore(database, absolute)
}

private inline fun <reified T> decodeStored(payload: String?): Stored<T> =
    if (payload == null) {
        Stored.Absent
    } else {
        try {
            Stored.Present(recipeJson.decodeFromString<T>(payload))
        } catch (_: IllegalArgumentException) {
            Stored.Invalid
        }
    }

internal fun createLibraryDirectory(directory: Path) {
    if ("posix" in directory.fileSystem.supportedFileAttributeViews()) {
        val ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        Files.createDirectories(directory, ownerOnly)
    } else {
        Files.createDirectories(directory)
    }
}
