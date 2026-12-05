package music.discovery

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path

private val metric = Metric("synthetic-fixture", "playcount")
private val category = CategoryId("fixture/album")
private val edition = Edition("synthetic-fixture", "demo", "2026-12-05T00:00:00Z")

fun main(args: Array<String>) =
    runBlocking {
        require(args.size in 1..2) { "Usage: fixtureCli -Poutput=FILE.zip; optional recipe supplied to MainKt" }
        val recipeFile = Path.of(args.getOrElse(1) { "build/demo-recipe.json" })
        val recipe =
            if (Files.exists(recipeFile)) {
                recipeJson.decodeFromString<Recipe>(Files.readString(recipeFile))
            } else {
                val value =
                    Recipe(
                        edition,
                        "Synthetic demo (not Grammy)",
                        setOf(category),
                        metrics = listOf(WeightedMetric(metric)),
                    )
                atomicWrite(recipeFile) { file -> Files.writeString(file, recipeJson.encodeToString(value)) }
                value
            }
        val tracks =
            (1..5).map {
                Recording(RecordingId("fixture", it.toString()), "Track $it", "Música 示例", "Demo album")
            }
        val snapshot =
            Snapshot(
                edition,
                listOf(Category(category, Parent.Root, "Demo category")),
                listOf(
                    Nomination(
                        "album",
                        category,
                        "https://example.invalid/fixture",
                        Classification.Genre("Pop"),
                        Entry.Album(ReleaseId("fixture", "release"), tracks),
                    ),
                    Nomination(
                        "track-1",
                        category,
                        "https://example.invalid/fixture",
                        Classification.Genre("Pop"),
                        Entry.Track(tracks.first()),
                    ),
                ),
            )
        val counts = tracks.zip(listOf(10L, 50L, 30L, 20L, 40L)).associate { (track, count) -> track.id to count }
        val generator =
            Generator(
                DiscoveryProvider { snapshot },
                PopularityProvider { album ->
                    album.map { Observation(metric, it.id, counts.getValue(it.id), edition.fetchedAt) }
                },
            )
        val plan = generator.generate(recipe)
        exportZip(plan, Path.of(args.first()))
        println("Synthetic fixture: ${plan.playlists.size} playlist(s), ${plan.entryCount} entries")
    }
