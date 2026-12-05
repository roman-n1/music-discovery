package music.discovery

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GenerationTest {
    private val primary = Metric("fixture-a", "playcount")
    private val alternate = Metric("fixture-b", "listeners")
    private val metrics = listOf(WeightedMetric(primary), WeightedMetric(alternate))
    private val tracks = (1..5).map { Recording(RecordingId("fixture", it.toString()), "Song $it", "Artista", "Album") }
    private val edition = Edition("fixture", "01", "2026-12-05T00:00:00Z")
    private val root = CategoryId("root")
    private val child = CategoryId("child")

    private fun observations(
        metric: Metric,
        values: List<Long>,
    ) = values.zip(tracks).map { (value, track) -> Observation(metric, track.id, value, edition.fetchedAt) }

    @Test
    fun topThreeSeparateNominationAndEvidence() =
        runTest {
            val categories = listOf(Category(root, Parent.Root, "All"), Category(child, Parent.Child(root), "Pop"))

            fun nomination(
                id: String,
                entry: Entry,
            ) = Nomination(id, child, "https://example.invalid/fixture", Classification.Genre("Pop"), entry)
            val items =
                listOf(
                    nomination("album", Entry.Album(ReleaseId("fixture", "a"), tracks)),
                    nomination("extra", Entry.Track(tracks.first())),
                    nomination("overlap", Entry.Track(tracks[1])),
                    nomination("excluded", Entry.Track(tracks.last()))
                        .copy(classification = Classification.Excluded("filtered")),
                )
            val recipe = Recipe(edition, "Fixture", setOf(root), metrics = metrics)
            assertEquals(recipe, Json.decodeFromString<Recipe>(Json.encodeToString(recipe)))
            val plan =
                Generator(
                    DiscoveryProvider { Snapshot(edition, categories, items) },
                    PopularityProvider { observations(primary, listOf(10, 50, 30, 20, 40)) },
                ).generate(recipe)
            assertEquals(
                listOf("2", "5", "3", "1"),
                plan.playlists
                    .single()
                    .tracks
                    .map { it.recording.id.value },
            )
            assertEquals(
                listOf("album", "overlap"),
                plan.playlists
                    .single()
                    .tracks
                    .first()
                    .evidence
                    .map(Evidence::nominationId),
            )
            assertEquals(4, plan.decisions.size)
            assertEquals(1, plan.decisions.count { it.outcome == Outcome.EXCLUDED })
            assertEquals(4, plan.uniqueTrackCount)
        }

    @Test
    fun missingIsNotZeroAndFallbackIsExplicit() {
        val short = observations(primary, listOf(10, 2, 5, 3))
        assertIs<RankingResult.Unresolved>(rank(tracks, short, metrics, Strategy.CONSENSUS, 3))
        val fallback = observations(alternate, listOf(0, 0, 0, 0, 0))
        val selected = assertIs<RankingResult.Ranked>(rank(tracks, short + fallback, metrics, Strategy.PRIORITY, 3))
        assertEquals(listOf(primary), selected.incomplete)
        assertEquals(listOf(alternate), selected.used)
        assertEquals(listOf("1", "2", "3"), selected.tracks.map { it.recording.id.value })
        assertTrue(selected.tracks.all { it.score == 0.5 })
        assertFailsWith<IllegalArgumentException> { WeightedMetric(primary, Double.NaN) }
        assertFailsWith<IllegalArgumentException> { WeightedMetric(primary, 0.0) }
    }

    @Test
    fun unionAndConsensusAreDeterministic() {
        val data = observations(primary, listOf(5, 4, 3, 2, 1)) + observations(alternate, listOf(1, 2, 3, 4, 5))
        val consensus = rank(tracks, data, metrics, Strategy.CONSENSUS, 2)
        assertEquals(consensus, rank(tracks.reversed(), data.reversed(), metrics, Strategy.CONSENSUS, 2))
        assertEquals(4, assertIs<RankingResult.Ranked>(rank(tracks, data, metrics, Strategy.UNION, 2)).tracks.size)
    }

    @Test
    fun weightedConsensusUsesNormalizedAverageTieRanks() {
        val data =
            observations(primary, listOf(10, 30, 30, 0, 20)) +
                observations(alternate, listOf(1, 2, 3, 4, 5))
        val weighted = listOf(WeightedMetric(primary, 3.0), WeightedMetric(alternate))
        val all = assertIs<RankingResult.Ranked>(rank(tracks, data, weighted, Strategy.CONSENSUS, 10))
        assertEquals(listOf("3", "2", "5", "1", "4"), all.tracks.map { it.recording.id.value })
        val expectedScores = listOf(0.78125, 0.71875, 0.625, 0.1875, 0.1875)
        expectedScores.zip(all.tracks).forEach { (expected, track) ->
            assertEquals(expected, track.score, absoluteTolerance = 1e-12)
        }
        assertEquals(listOf(primary, alternate), all.used)
        val one = assertIs<RankingResult.Ranked>(rank(tracks, data, weighted, Strategy.CONSENSUS, 1))
        assertEquals(all.tracks.take(1), one.tracks)
    }

    @Test
    fun emptyCohortsStayUnresolvedAndSingletonsHaveFullScore() {
        val input = observations(primary, listOf(0))
        assertIs<RankingResult.Unresolved>(rank(emptyList(), input, metrics, Strategy.PRIORITY, 1))
        val single = assertIs<RankingResult.Ranked>(rank(tracks.take(1), input, metrics, Strategy.PRIORITY, 3))
        assertEquals(1.0, single.tracks.single().score)
        assertEquals(listOf(alternate), single.incomplete)
        assertFailsWith<IllegalArgumentException> { rank(tracks, input, metrics, Strategy.CONSENSUS, 0) }
        assertFailsWith<IllegalArgumentException> { rank(tracks, input, metrics, Strategy.CONSENSUS, 11) }
    }

    @Test
    fun splittingConservesInputsForEveryCapAndDoesNotCreateEmptyParts() {
        for (cap in 1..17) {
            for (size in 0..70) {
                val original = (1..size).toList()
                val parts = split(original, Limit.Maximum(cap))
                assertEquals(original, parts.flatten())
                assertTrue(parts.all { it.size in 1..cap })
            }
        }
        assertEquals(listOf(100, 100, 50), split((1..250).toList(), Limit.Maximum(100)).map { it.size })
    }

    @Test
    fun hierarchyExclusionWinsAndUnknownCategoriesStayVisible() {
        val taxonomy = Taxonomy(listOf(Category(root, Parent.Root, "All"), Category(child, Parent.Child(root), "Pop")))
        assertEquals(setOf(root, child), taxonomy.selected(setOf(root), emptySet()))
        assertEquals(setOf(root), taxonomy.selected(setOf(root), setOf(child)))
        assertEquals(setOf(CategoryId("old-edition")), taxonomy.stale(setOf(root, CategoryId("old-edition"))))
        assertFailsWith<IllegalArgumentException> {
            Taxonomy(listOf(Category(root, Parent.Child(child), "A"), Category(child, Parent.Child(root), "B")))
        }
    }

    @Test
    fun dedupIsIdempotentAndPreservesEvidence() {
        val source = "https://example.invalid/fixture"
        val first = Evidence("a", child, source, "track", ReleaseEvidence.NotApplicable, emptyList())
        val second = first.copy(nominationId = "b")
        val picks =
            listOf(
                Pick(tracks.first(), Score.Unscored, listOf(first)),
                Pick(tracks.first(), Score.Ranked(0.5), listOf(second)),
            )
        val output = deduplicate(picks)
        assertEquals(output, deduplicate(output))
        assertEquals(listOf(first, second), output.single().evidence)
        assertEquals(Score.Ranked(0.5), output.single().score)
    }
}
