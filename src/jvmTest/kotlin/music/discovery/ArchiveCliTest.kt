package music.discovery

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ArchiveCliTest {
    @Test
    fun ranksArchivedAlbumAndReportsSeparateNomination() =
        withOutput { output ->
            generateArchive(snapshot, recipe, observations, output, PartialExport.Reject)
            ZipFile(output.toFile()).use { zip ->
                val report = zip.getInputStream(zip.getEntry("report.json")).bufferedReader().use { it.readText() }
                val plan = recipeJson.decodeFromString<PlaylistPlan>(report)
                assertEquals(4, plan.entryCount)
                assertEquals(
                    listOf("2", "5", "3", "1"),
                    plan.playlists
                        .single()
                        .tracks
                        .map { it.recording.id.value },
                )
                assertEquals(2, plan.decisions.size)
                assertFalse(plan.partial)
            }
        }

    @Test
    fun missingEvidenceRequiresExplicitPartialExport() =
        withOutput { output ->
            val missing = """{"schema":1,"observations":[]}"""
            assertFailsWith<IllegalStateException> {
                generateArchive(snapshot, recipe, missing, output, PartialExport.Reject)
            }
            assertFalse(Files.exists(output))
            generateArchive(snapshot, recipe, missing, output, PartialExport.Allow)
            ZipFile(output.toFile()).use { zip ->
                val report = zip.getInputStream(zip.getEntry("report.json")).bufferedReader().use { it.readText() }
                val plan = recipeJson.decodeFromString<PlaylistPlan>(report)
                assertEquals(1, plan.unresolvedCount)
                assertEquals(1, plan.entryCount)
            }
        }

    @Test
    fun rejectsForeignOrDuplicateEvidenceBeforeWritingAnything() =
        withOutput { output ->
            val foreign = observations.replace("\"value\": \"1\"", "\"value\": \"unknown\"")
            assertFailsWith<IllegalArgumentException> {
                generateArchive(snapshot, recipe, foreign, output, PartialExport.Allow)
            }
            assertFalse(Files.exists(output))
            val archive = recipeJson.decodeFromString<ObservationArchive>(observations)
            val repeated = archive.observations + archive.observations.first()
            val duplicates = recipeJson.encodeToString(archive.copy(observations = repeated))
            assertFailsWith<IllegalArgumentException> {
                generateArchive(snapshot, recipe, duplicates, output, PartialExport.Allow)
            }
            assertFalse(Files.exists(output))
        }

    private fun withOutput(test: suspend (Path) -> Unit) =
        runTest {
            val directory = Files.createTempDirectory("music-discovery-cli")
            val output = directory.resolve("playlists.zip")
            try {
                test(output)
            } finally {
                Files.deleteIfExists(output)
                Files.delete(directory)
            }
        }

    private companion object {
        private val snapshot = Files.readString(Path.of("examples/demo/nomination-archive.json"))
        private val recipe = Files.readString(Path.of("examples/demo/recipe.json"))
        private val observations = Files.readString(Path.of("examples/demo/observations.json"))
    }
}
