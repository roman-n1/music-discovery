package music.discovery.persistence

import kotlinx.serialization.Serializable
import music.discovery.ConfirmedCsvTrack
import music.discovery.LocalPlaylist
import music.discovery.MAX_CATALOG_ROWS
import music.discovery.OmittedCsvTrack
import music.discovery.Recipe
import kotlin.jvm.JvmInline

@JvmInline
internal value class RecipeId(
    val value: String,
) {
    init {
        require(value.isNotBlank())
    }
}

@Serializable
internal data class ReviewCheckpoint(
    val input: LocalPlaylist,
    val confirmed: List<ConfirmedCsvTrack>,
    val omitted: List<OmittedCsvTrack>,
    val schema: Int = 1,
) {
    init {
        require(schema == 1)
        require(input.tracks.size in 1..MAX_CATALOG_ROWS)
        val reviewed = confirmed.map { it.source } + omitted.map { it.track }
        require(reviewed.sortedBy { it.row } == input.tracks.take(reviewed.size))
        require(reviewed.map { it.row }.distinct().size == reviewed.size)
        require(reviewed.size < input.tracks.size || confirmed.isNotEmpty())
    }
}

internal sealed interface Stored<out T> {
    data class Present<T>(
        val value: T,
    ) : Stored<T>

    data object Absent : Stored<Nothing>

    data object Invalid : Stored<Nothing>
}

internal interface LibraryStore {
    suspend fun storeRecipe(
        id: RecipeId,
        recipe: Recipe,
    )

    suspend fun recipe(id: RecipeId): Stored<Recipe>

    suspend fun storeReview(checkpoint: ReviewCheckpoint)

    suspend fun review(): Stored<ReviewCheckpoint>

    suspend fun clearReview()
}
