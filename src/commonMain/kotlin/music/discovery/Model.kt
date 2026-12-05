package music.discovery

import kotlinx.serialization.Serializable

@Serializable
data class CategoryId(
    val value: String,
) {
    init {
        require(value.isNotBlank())
    }
}

@Serializable
sealed interface Parent {
    @Serializable
    data object Root : Parent

    @Serializable
    data class Child(
        val id: CategoryId,
    ) : Parent
}

@Serializable
data class Category(
    val id: CategoryId,
    val parent: Parent,
    val label: String,
)

class Taxonomy(
    private val categories: List<Category>,
) {
    private val byId = categories.associateBy(Category::id)

    init {
        require(byId.size == categories.size) { "Duplicate category ID" }
        categories.forEach { category ->
            val visited = mutableSetOf(category.id)
            var parent = category.parent
            while (parent is Parent.Child) {
                val id = parent.id
                require(visited.add(id)) { "Cyclic taxonomy" }
                parent = requireNotNull(byId[id]) { "Missing category parent" }.parent
            }
        }
    }

    fun stale(ids: Set<CategoryId>): Set<CategoryId> = ids - byId.keys

    fun subtree(id: CategoryId): Set<CategoryId> {
        require(id in byId)
        val result = mutableSetOf(id)
        val pending = ArrayDeque(listOf(id))
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            categories.filter { it.parent == Parent.Child(next) }.forEach {
                pending.add(it.id)
                result.add(it.id)
            }
        }
        return result
    }

    fun selected(
        included: Set<CategoryId>,
        excluded: Set<CategoryId>,
    ): Set<CategoryId> =
        included.filter { it in byId }.flatMap(::subtree).toSet() -
            excluded.filter { it in byId }.flatMap(::subtree).toSet()
}

@Serializable
data class RecordingId(
    val namespace: String,
    val value: String,
) {
    init {
        require(namespace.isNotBlank() && value.isNotBlank())
    }
}

@Serializable
data class Recording(
    val id: RecordingId,
    val title: String,
    val artist: String,
    val album: String,
)

@Serializable
data class ReleaseId(
    val namespace: String,
    val value: String,
)

@Serializable
data class Edition(
    val source: String,
    val id: String,
    val fetchedAt: String,
)

@Serializable
sealed interface AlbumCredit {
    @Serializable
    data object Undeclared : AlbumCredit

    @Serializable
    data class Declared(
        val title: String,
        val artist: String,
    ) : AlbumCredit {
        init {
            require(title.isNotBlank() && artist.isNotBlank())
        }
    }
}

@Serializable
sealed interface Entry {
    @Serializable
    data class Album(
        val release: ReleaseId,
        val tracklist: List<Recording>,
        val credit: AlbumCredit = AlbumCredit.Undeclared,
    ) : Entry {
        init {
            require(tracklist.map(Recording::id).distinct().size == tracklist.size)
        }
    }

    @Serializable
    data class Track(
        val recording: Recording,
    ) : Entry

    @Serializable
    data class Unresolved(
        val reason: String,
    ) : Entry
}

@Serializable
sealed interface Classification {
    @Serializable
    data class Genre(
        val name: String,
    ) : Classification

    @Serializable
    data class Review(
        val reason: String,
    ) : Classification

    @Serializable
    data class Excluded(
        val reason: String,
    ) : Classification
}

@Serializable
data class Nomination(
    val id: String,
    val category: CategoryId,
    val sourceUrl: String,
    val classification: Classification,
    val entry: Entry,
)

@Serializable
data class Snapshot(
    val edition: Edition,
    val categories: List<Category>,
    val nominations: List<Nomination>,
) {
    init {
        val taxonomy = Taxonomy(categories)
        require(taxonomy.stale(nominations.map(Nomination::category).toSet()).isEmpty())
        require(nominations.map(Nomination::id).distinct().size == nominations.size)
    }
}

fun interface DiscoveryProvider {
    suspend fun snapshot(): Snapshot
}

@Serializable
data class Metric(
    val provider: String,
    val name: String,
)

@Serializable
sealed interface ObservationSource {
    @Serializable
    data object Undeclared : ObservationSource

    @Serializable
    data class ProviderLink(
        val url: String,
    ) : ObservationSource {
        init {
            require(url.startsWith("https://"))
        }
    }
}

@Serializable
data class Observation(
    val metric: Metric,
    val recording: RecordingId,
    val value: Long,
    val observedAt: String,
    val source: ObservationSource = ObservationSource.Undeclared,
) {
    init {
        require(value >= 0)
    }
}

fun interface PopularityProvider {
    suspend fun observe(tracklist: List<Recording>): List<Observation>
}

@Serializable
data class WeightedMetric(
    val metric: Metric,
    val weight: Double = 1.0,
) {
    init {
        require(weight.isFinite() && weight > 0)
    }
}

@Serializable
enum class Strategy { PRIORITY, CONSENSUS, UNION }

@Serializable
enum class Grouping { SINGLE, GENRE, CATEGORY, ARTIST }

@Serializable
enum class Ordering { SCORE, ARTIST, ALBUM, SHUFFLE }

@Serializable
sealed interface Limit {
    @Serializable
    data object Unlimited : Limit

    @Serializable
    data class Maximum(
        val count: Int,
    ) : Limit {
        init {
            require(count > 0)
        }
    }
}

internal const val MAX_TOP_TRACKS = 10

@Serializable
data class Recipe(
    val edition: Edition,
    val titlePrefix: String,
    val selected: Set<CategoryId>,
    val excluded: Set<CategoryId> = emptySet(),
    val topN: Int = 3,
    val separatelyNominated: Boolean = true,
    val deduplicate: Boolean = true,
    val grouping: Grouping = Grouping.GENRE,
    val limit: Limit = Limit.Unlimited,
    val strategy: Strategy = Strategy.PRIORITY,
    val metrics: List<WeightedMetric>,
    val ordering: Ordering = Ordering.SCORE,
    val seed: Int = 0,
    val schema: Int = 1,
) {
    init {
        require(schema == 1 && topN in 1..MAX_TOP_TRACKS && titlePrefix.isNotBlank())
        require(metrics.isNotEmpty() && metrics.map(WeightedMetric::metric).distinct().size == metrics.size)
    }
}
