package music.discovery

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
sealed interface Score {
    @Serializable
    data object Unscored : Score

    @Serializable
    data class Ranked(
        val value: Double,
    ) : Score
}

@Serializable
sealed interface ReleaseEvidence {
    @Serializable
    data object NotApplicable : ReleaseEvidence

    @Serializable
    data class Nominated(
        val id: ReleaseId,
    ) : ReleaseEvidence
}

@Serializable
data class Evidence(
    val nominationId: String,
    val category: CategoryId,
    val sourceUrl: String,
    val rule: String,
    val release: ReleaseEvidence,
    val observations: List<Observation>,
)

@Serializable
data class Pick(
    val recording: Recording,
    val score: Score,
    val evidence: List<Evidence>,
)

@Serializable
enum class Outcome { INCLUDED, EXCLUDED, UNRESOLVED }

@Serializable
data class Decision(
    val nomination: Nomination,
    val outcome: Outcome,
    val reason: String,
)

@Serializable
data class Playlist(
    val title: String,
    val tracks: List<Pick>,
)

@Serializable
data class PlaylistPlan(
    val recipe: Recipe,
    val playlists: List<Playlist>,
    val decisions: List<Decision>,
    val staleCategories: List<CategoryId>,
    val schema: Int = 1,
    val methodology: String = "album-normalized-rank-v1",
) {
    val unresolvedCount: Int get() = decisions.count { it.outcome == Outcome.UNRESOLVED }
    val entryCount: Int get() = playlists.sumOf { it.tracks.size }
    val uniqueTrackCount: Int get() =
        playlists
            .flatMap { it.tracks }
            .map { it.recording.id }
            .distinct()
            .size
    val partial: Boolean get() = unresolvedCount > 0 || staleCategories.isNotEmpty()
}

class Generator private constructor(
    private val discovery: DiscoveryProvider,
    private val albums: AlbumPopularityProvider,
) {
    constructor(discovery: DiscoveryProvider, popularity: PopularityProvider) :
        this(discovery, tracklistAdapter(popularity))

    companion object {
        internal fun withAlbumEvidence(
            discovery: DiscoveryProvider,
            albums: AlbumPopularityProvider,
        ): Generator = Generator(discovery, albums)
    }

    suspend fun generate(recipe: Recipe): PlaylistPlan {
        val snapshot = discovery.snapshot()
        require(recipe.edition.source == snapshot.edition.source && recipe.edition.id == snapshot.edition.id)
        val taxonomy = Taxonomy(snapshot.categories)
        val selected = taxonomy.selected(recipe.selected, recipe.excluded)
        val stale = taxonomy.stale(recipe.selected + recipe.excluded).sortedBy(CategoryId::value)
        val decisions = mutableListOf<Decision>()
        val groups = linkedMapOf<String, MutableList<Pick>>()
        val labels = snapshot.categories.associate { it.id to it.label }
        for (nomination in snapshot.nominations.sortedBy(Nomination::id)) {
            if (nomination.category !in selected) continue
            val result = resolve(recipe, nomination)
            decisions.add(Decision(nomination, result.outcome, result.reason))
            result.picks.forEach { pick ->
                val label =
                    when (recipe.grouping) {
                        Grouping.SINGLE -> "All tracks"
                        Grouping.GENRE -> (nomination.classification as Classification.Genre).name
                        Grouping.CATEGORY -> labels.getValue(nomination.category)
                        Grouping.ARTIST -> pick.recording.artist
                    }
                groups.getOrPut(label) { mutableListOf() }.add(pick)
            }
        }
        val playlists =
            groups.toSortedPairs().flatMap { (group, raw) ->
                val tracks = ordered(if (recipe.deduplicate) deduplicate(raw) else raw, recipe)
                val parts = split(tracks, recipe.limit)
                parts.mapIndexed { index, part ->
                    val title = "${recipe.titlePrefix} - $group"
                    Playlist(if (parts.size == 1) title else "$title (Part ${index + 1})", part)
                }
            }
        return PlaylistPlan(recipe.copy(edition = snapshot.edition), playlists, decisions, stale)
    }

    private suspend fun resolve(
        recipe: Recipe,
        n: Nomination,
    ): Resolution =
        when (val genre = n.classification) {
            is Classification.Excluded -> {
                Resolution(Outcome.EXCLUDED, genre.reason)
            }

            is Classification.Review -> {
                Resolution(Outcome.UNRESOLVED, genre.reason)
            }

            is Classification.Genre -> {
                when (val entry = n.entry) {
                    is Entry.Unresolved -> {
                        Resolution(Outcome.UNRESOLVED, entry.reason)
                    }

                    is Entry.Track -> {
                        if (recipe.separatelyNominated) {
                            val evidence = n.evidence("separate nomination")
                            val pick = Pick(entry.recording, Score.Unscored, listOf(evidence))
                            Resolution(Outcome.INCLUDED, "Separately nominated recording", listOf(pick))
                        } else {
                            Resolution(Outcome.EXCLUDED, "Separate nominations are disabled")
                        }
                    }

                    is Entry.Album -> {
                        resolveAlbum(recipe, n, entry)
                    }
                }
            }
        }

    private suspend fun resolveAlbum(
        recipe: Recipe,
        n: Nomination,
        album: Entry.Album,
    ): Resolution {
        val observed = albums.observe(album)
        if (observed is AlbumObservations.Unavailable) {
            return Resolution(Outcome.UNRESOLVED, observed.reason.description)
        }
        val evidence = (observed as AlbumObservations.Available).observations
        return when (val ranking = rank(album.tracklist, evidence, recipe.metrics, recipe.strategy, recipe.topN)) {
            is RankingResult.Unresolved -> {
                Resolution(Outcome.UNRESOLVED, "No complete popularity cohort for nominated release")
            }

            is RankingResult.Ranked -> {
                val missing = ranking.incomplete.joinToString { "${it.provider}:${it.name}" }
                val ranked = "Ranked nominated release"
                val reason = if (missing.isEmpty()) ranked else "$ranked; incomplete: $missing"
                val release = ReleaseEvidence.Nominated(album.release)
                val picks =
                    ranking.tracks.map { track ->
                        val evidence = n.evidence(reason, release, track.evidence)
                        Pick(track.recording, Score.Ranked(track.score), listOf(evidence))
                    }
                Resolution(Outcome.INCLUDED, reason, picks)
            }
        }
    }
}

private fun tracklistAdapter(popularity: PopularityProvider): AlbumPopularityProvider =
    AlbumPopularityProvider { album ->
        AlbumObservations.Available(popularity.observe(album.tracklist))
    }

private data class Resolution(
    val outcome: Outcome,
    val reason: String,
    val picks: List<Pick> = emptyList(),
)

private fun Nomination.evidence(
    rule: String,
    release: ReleaseEvidence = ReleaseEvidence.NotApplicable,
    observations: List<Observation> = emptyList(),
) = Evidence(id, category, sourceUrl, rule, release, observations)

private fun <T> Map<String, T>.toSortedPairs(): List<Pair<String, T>> = toList().sortedBy { it.first }

internal fun deduplicate(items: List<Pick>): List<Pick> =
    items.groupBy { it.recording.id }.values.map { duplicates ->
        val first = duplicates.first()
        val best = duplicates.map(Pick::score).filterIsInstance<Score.Ranked>().maxByOrNull(Score.Ranked::value)
        first.copy(score = best ?: Score.Unscored, evidence = duplicates.flatMap(Pick::evidence).distinct())
    }

internal fun <T> split(
    items: List<T>,
    limit: Limit,
): List<List<T>> =
    when (limit) {
        Limit.Unlimited -> if (items.isEmpty()) emptyList() else listOf(items)
        is Limit.Maximum -> items.chunked(limit.count)
    }

private fun ordered(
    tracks: List<Pick>,
    recipe: Recipe,
): List<Pick> {
    val stable = compareBy<Pick> { it.recording.id.namespace }.thenBy { it.recording.id.value }
    return when (recipe.ordering) {
        Ordering.SCORE -> {
            tracks.sortedWith(
                compareBy<Pick> { it.score is Score.Unscored }
                    .thenByDescending { (it.score as? Score.Ranked)?.value ?: 0.0 }
                    .then(stable),
            )
        }

        Ordering.ARTIST -> {
            tracks.sortedWith(compareBy<Pick> { it.recording.artist }.then(stable))
        }

        Ordering.ALBUM -> {
            tracks.sortedWith(compareBy<Pick> { it.recording.album }.then(stable))
        }

        Ordering.SHUFFLE -> {
            tracks.sortedWith(stable).shuffled(Random(recipe.seed))
        }
    }
}
