package music.discovery

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import music.discovery.provider.SnapshotImport
import music.discovery.provider.importSnapshot
import java.nio.file.Files
import java.nio.file.Path

internal enum class PartialExport { Reject, Allow }

@Serializable
internal data class ObservationArchive(
    val schema: Int,
    val observations: List<Observation>,
)

private const val PATH_COUNT = 4

fun main(args: Array<String>) {
    val policy = if (args.lastOrNull() == "--allow-partial") PartialExport.Allow else PartialExport.Reject
    val paths = if (policy == PartialExport.Allow) args.dropLast(1) else args.toList()
    require(paths.size == PATH_COUNT) {
        "Usage: ArchiveCliKt SNAPSHOT.json RECIPE.json OBSERVATIONS.json OUTPUT.zip [--allow-partial]"
    }
    val (snapshot, recipe, observations) = paths.map(Path::of)
    val output = Path.of(paths.last())
    val plan =
        runBlocking {
            generateArchive(
                Files.readString(snapshot),
                Files.readString(recipe),
                Files.readString(observations),
                output,
                policy,
            )
        }
    val status = if (plan.partial) "partial" else "complete against supplied inputs"
    println("Local archive ($status): ${plan.playlists.size} playlist(s), ${plan.entryCount} entries")
}

internal suspend fun generateArchive(
    snapshotJson: String,
    recipeText: String,
    observationsJson: String,
    output: Path,
    policy: PartialExport,
): PlaylistPlan {
    val plan = planArchive(snapshotJson, recipeText, observationsJson)
    check(!plan.partial || policy == PartialExport.Allow) {
        "Partial result: ${plan.unresolvedCount} unresolved nominations and " +
            "${plan.staleCategories.size} stale categories. Opt in with --allow-partial."
    }
    exportZip(plan, output)
    return plan
}

internal suspend fun planArchive(
    snapshotJson: String,
    recipeText: String,
    observationsJson: String,
): PlaylistPlan {
    val imported = importSnapshot(snapshotJson)
    check(imported is SnapshotImport.Complete) { "Nomination snapshot did not pass manifest validation: $imported" }
    val snapshot = imported.snapshot
    val recipe = recipeJson.decodeFromString<Recipe>(recipeText)
    val declared = recipeJson.decodeFromString<ObservationArchive>(observationsJson)
    require(declared.schema == 1) { "Unsupported observation archive schema" }
    val trackIds = snapshot.nominations.flatMap { it.entry.recordingIds() }.toSet()
    val rows = declared.observations
    require(rows.all { it.recording in trackIds && it.observedAt.isNotBlank() }) {
        "An observation refers to an unknown recording or lacks its timestamp"
    }
    require(rows.distinctBy { it.recording to it.metric }.size == rows.size) {
        "Duplicate observation for one recording and metric"
    }
    val byRecording = rows.groupBy(Observation::recording)
    val generator =
        Generator(
            DiscoveryProvider { snapshot },
            PopularityProvider { tracks -> tracks.flatMap { byRecording[it.id].orEmpty() } },
        )
    return generator.generate(recipe)
}

private fun Entry.recordingIds(): List<RecordingId> =
    when (this) {
        is Entry.Album -> tracklist.map(Recording::id)
        is Entry.Track -> listOf(recording.id)
        is Entry.Unresolved -> emptyList()
    }
