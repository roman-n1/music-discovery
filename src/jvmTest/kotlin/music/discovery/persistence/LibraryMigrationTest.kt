package music.discovery.persistence

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import music.discovery.Recipe
import music.discovery.credential.ConnectionRecord
import music.discovery.credential.OptionalProvider
import music.discovery.parseLocalCsv
import music.discovery.recipeJson
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryMigrationTest {
    @OptIn(ExperimentalPathApi::class)
    @Test
    fun versionOneOpensWithoutLosingRecipesOrReview() =
        runTest {
            val directory = createTempDirectory()
            val path = directory.resolve("library.sqlite")
            val recipe = resourceText("/demo/recipe.json")
            val review = ReviewCheckpoint(parseLocalCsv("title,artist\nExample,Artist"), emptyList(), emptyList())
            try {
                makeV1(path, recipe, recipeJson.encodeToString(review))
                openLibrary(path).use { database ->
                    val expected = Stored.Present(recipeJson.decodeFromString<Recipe>(recipe))
                    assertEquals(expected, database.recipe(RecipeId("existing")))
                    assertEquals(Stored.Present(review), database.review())
                    assertEquals(ConnectionRecord.Absent, database.connections.lookup(OptionalProvider.LastFm))
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    private fun makeV1(
        path: Path,
        recipe: String,
        review: String,
    ) {
        val schema = Json.parseToJsonElement(resourceText("/music.discovery.persistence.LibraryDatabase/1.json"))
        val database = schema.jsonObject.getValue("database").jsonObject
        BundledSQLiteDriver().open(path.toString()).use { connection ->
            database.getValue("entities").jsonArray.forEach { entry ->
                val entity = entry.jsonObject
                val template = entity.getValue("createSql").jsonPrimitive.content
                val table = entity.getValue("tableName").jsonPrimitive.content
                connection.execSQL(template.replace("\${TABLE_NAME}", table))
            }
            database.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("PRAGMA user_version = 1")
            connection.insertPayload("INSERT INTO recipes (id, payload) VALUES ('existing', ?)", recipe)
            connection.insertPayload("INSERT INTO online_review (id, payload) VALUES (0, ?)", review)
        }
    }

    private fun resourceText(path: String): String =
        requireNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readText() }
}

private fun SQLiteConnection.insertPayload(
    sql: String,
    payload: String,
) {
    prepare(sql).use { statement ->
        statement.bindText(1, payload)
        statement.step()
    }
}
