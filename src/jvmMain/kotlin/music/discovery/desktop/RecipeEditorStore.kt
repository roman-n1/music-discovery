package music.discovery.desktop

import androidx.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import music.discovery.Recipe
import music.discovery.persistence.RecipeId
import music.discovery.persistence.RoomLibraryStore
import music.discovery.persistence.Stored
import music.discovery.persistence.openLibrary
import music.discovery.provider.SnapshotImport
import music.discovery.provider.importSnapshot
import java.awt.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

private const val MAX_ARCHIVE_BYTES = 8 * 1024 * 1024
private val recipeId = RecipeId("desktop-award-recipe")

internal enum class RecipeProblem {
    InvalidArchive,
    IncompleteArchive,
    FileUnavailable,
    StorageUnavailable,
    CorruptRecipe,
}

internal sealed interface RecipeLoad {
    data class Ready(
        val archive: SnapshotImport.Complete,
    ) : RecipeLoad

    data class Failed(
        val problem: RecipeProblem,
    ) : RecipeLoad

    data object Cancelled : RecipeLoad
}

internal sealed interface SavedRecipe {
    data class Existing(
        val value: Recipe,
    ) : SavedRecipe

    data object Absent : SavedRecipe

    data class Failed(
        val problem: RecipeProblem,
    ) : SavedRecipe
}

internal enum class RecipeWrite { Saved, Failed }

internal interface RecipeLibrary {
    suspend fun previous(): SavedRecipe

    suspend fun save(recipe: Recipe): RecipeWrite
}

internal fun interface RecipeArchiveFile {
    suspend fun choose(): RecipeLoad
}

internal class DesktopRecipeArchiveFile(
    private val owner: Component,
) : RecipeArchiveFile {
    override suspend fun choose(): RecipeLoad {
        val path =
            withContext(Dispatchers.Swing) {
                JFileChooser()
                    .apply {
                        dialogTitle = desktopText("recipeChoose")
                        fileFilter = FileNameExtensionFilter("JSON", "json")
                    }.let { chooser ->
                        if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                            chooser.selectedFile?.toPath()
                        } else {
                            null
                        }
                    }
            } ?: return RecipeLoad.Cancelled
        return withContext(Dispatchers.IO) { readRecipeArchive(path) }
    }
}

internal class DesktopRecipeLibrary(
    private val path: Path,
) : RecipeLibrary {
    override suspend fun previous(): SavedRecipe =
        withLibrary(SavedRecipe.Failed(RecipeProblem.StorageUnavailable)) {
            when (val stored = it.recipe(recipeId)) {
                is Stored.Present -> SavedRecipe.Existing(stored.value)
                Stored.Absent -> SavedRecipe.Absent
                Stored.Invalid -> SavedRecipe.Failed(RecipeProblem.CorruptRecipe)
            }
        }

    override suspend fun save(recipe: Recipe): RecipeWrite =
        withLibrary(RecipeWrite.Failed) {
            it.storeRecipe(recipeId, recipe)
            RecipeWrite.Saved
        }

    private suspend fun <T> withLibrary(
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

internal fun readRecipeArchive(path: Path): RecipeLoad =
    try {
        val bytes = Files.newInputStream(path).use { it.readNBytes(MAX_ARCHIVE_BYTES + 1) }
        if (bytes.size > MAX_ARCHIVE_BYTES) {
            RecipeLoad.Failed(RecipeProblem.InvalidArchive)
        } else {
            when (val archive = importSnapshot(bytes.decodeToString(throwOnInvalidSequence = true))) {
                is SnapshotImport.Complete -> RecipeLoad.Ready(archive)
                is SnapshotImport.Incomplete -> RecipeLoad.Failed(RecipeProblem.IncompleteArchive)
                is SnapshotImport.Rejected -> RecipeLoad.Failed(RecipeProblem.InvalidArchive)
            }
        }
    } catch (_: IOException) {
        RecipeLoad.Failed(RecipeProblem.FileUnavailable)
    } catch (_: IllegalArgumentException) {
        RecipeLoad.Failed(RecipeProblem.InvalidArchive)
    }
