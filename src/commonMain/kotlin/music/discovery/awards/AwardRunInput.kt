package music.discovery.awards

import kotlinx.serialization.Serializable
import music.discovery.Recipe
import music.discovery.Snapshot

/** User-supplied nomination identities and recipe; never contains a credential or provider counts. */
@Serializable
internal data class AwardRunInput(
    val snapshot: Snapshot,
    val recipe: Recipe,
    val sourceUrl: String,
) {
    init {
        require(snapshot.edition.source == recipe.edition.source && snapshot.edition.id == recipe.edition.id)
        require(sourceUrl.startsWith("https://"))
    }
}

internal sealed interface AwardInputRead {
    data class Found(
        val input: AwardRunInput,
    ) : AwardInputRead

    data object Missing : AwardInputRead

    data object Unavailable : AwardInputRead
}

internal enum class AwardInputWrite { Saved, Unavailable }

internal interface AwardRunJournal {
    suspend fun previous(): AwardInputRead

    suspend fun remember(input: AwardRunInput): AwardInputWrite
}
