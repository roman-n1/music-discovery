package music.discovery.persistence

import kotlinx.coroutines.test.runTest
import music.discovery.ConfirmedCsvTrack
import music.discovery.Recipe
import music.discovery.parseLocalCsv
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import music.discovery.recipeJson
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RoomLibraryStoreTest {
    @Test
    fun reopeningRestoresRecipeAndExplicitlySavedReviewIndependently() =
        runTest {
            val directory = createTempDirectory()
            val database = directory.resolve("library.sqlite")
            val id = RecipeId("grammy-fixture")
            val recipe = demoRecipe()
            val checkpoint = sampleCheckpoint()
            try {
                openLibrary(database).use { store ->
                    assertEquals(Stored.Absent, store.recipe(id))
                    assertEquals(Stored.Absent, store.review())
                    store.storeRecipe(id, recipe)
                    store.storeReview(checkpoint)
                }
                openLibrary(database).use { store ->
                    assertEquals(Stored.Present(recipe), store.recipe(id))
                    assertEquals(Stored.Present(checkpoint), store.review())
                    store.clearReview()
                }
                openLibrary(database).use { store ->
                    assertEquals(Stored.Present(recipe), store.recipe(id))
                    assertEquals(Stored.Absent, store.review())
                }
            } finally {
                Files.list(directory).use { entries -> entries.forEach(Files::delete) }
                Files.delete(directory)
            }
        }

    @Test
    fun aCheckpointCannotHideAnUnreviewedPrefix() {
        val valid = sampleCheckpoint()
        val second = valid.confirmed.single().copy(source = valid.input.tracks.last())
        assertFailsWith<IllegalArgumentException> { valid.copy(confirmed = listOf(second)) }
    }

    private fun demoRecipe(): Recipe =
        requireNotNull(javaClass.getResourceAsStream("/demo/recipe.json"))
            .bufferedReader()
            .use { recipeJson.decodeFromString(it.readText()) }
}

private fun sampleCheckpoint(): ReviewCheckpoint {
    val input = parseLocalCsv("title,artist\nExample,Artist\nLater,Artist\n")
    val id = RecordingMbid("11111111-0000-0000-0000-000000000000")
    val chosen = RecordingCandidate(id, "Example", "Artist", "live", emptyList())
    return ReviewCheckpoint(input, listOf(ConfirmedCsvTrack(input.tracks.first(), chosen)), emptyList())
}
