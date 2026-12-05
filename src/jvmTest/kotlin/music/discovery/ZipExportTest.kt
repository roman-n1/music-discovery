package music.discovery

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZipExportTest {
    @Test
    fun unicodeCsvAndManifestRoundTrip() {
        val recipe =
            Recipe(
                Edition("fixture", "demo", "2026-12-05T00:00:00Z"),
                "Fixture",
                emptySet(),
                metrics = listOf(WeightedMetric(Metric("fixture", "playcount"))),
            )
        val recording = Recording(RecordingId("fixture", "1"), "Canção, \"光\"", "Бьорк", "Edição")
        val pick = Pick(recording, Score.Unscored, emptyList())
        val plan = PlaylistPlan(recipe, listOf(Playlist("../../Pop", listOf(pick))), emptyList(), emptyList())
        val directory = Files.createTempDirectory("music-zip-test")
        val output = directory.resolve("test.zip")
        try {
            exportZip(plan, output)
            ZipFile(output.toFile()).use { zip ->
                val manifest =
                    recipeJson
                        .parseToJsonElement(
                            zip.getInputStream(zip.getEntry("manifest.json")).reader().readText(),
                        ).jsonObject
                assertEquals("1", manifest.getValue("playlistEntries").jsonPrimitive.content)
                val hashes = manifest.getValue("sha256").jsonObject
                val csvName = hashes.keys.single { it.endsWith(".csv") }
                assertTrue(".." !in csvName)
                val bytes = zip.getInputStream(zip.getEntry(csvName)).readBytes()
                assertEquals("title,artist,album\r\n\"Canção, \"\"光\"\"\",Бьорк,Edição\r\n", bytes.decodeToString())
                assertEquals(
                    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString(),
                    hashes.getValue(csvName).jsonPrimitive.content,
                )
                val report = zip.getInputStream(zip.getEntry("report.json")).reader().readText()
                assertEquals(plan, recipeJson.decodeFromString<PlaylistPlan>(report))
            }
        } finally {
            Files.deleteIfExists(output)
            Files.deleteIfExists(directory)
        }
    }
}
