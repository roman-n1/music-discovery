package music.discovery.provider

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import music.discovery.CategoryId
import music.discovery.Snapshot

/**
 * The manifest is supplied by the authorized snapshot source, not derived from the parsed rows.
 * Completeness is relative to that manifest, never a certification of an awards site's contents.
 */
@Serializable
data class NominationArchive(
    val schema: Int,
    val sourceUrl: String,
    val expectedCategories: List<CategoryId>,
    val expectedNominations: List<String>,
    val snapshot: Snapshot,
)

sealed interface SnapshotImport {
    data class Complete(
        val snapshot: Snapshot,
        val sourceUrl: String,
    ) : SnapshotImport

    data class Incomplete(
        val sourceUrl: String,
        val missingCategories: List<CategoryId>,
        val unexpectedCategories: List<CategoryId>,
        val missingNominations: List<String>,
        val unexpectedNominations: List<String>,
    ) : SnapshotImport

    data class Rejected(
        val reason: ArchiveError,
    ) : SnapshotImport
}

enum class ArchiveError { INVALID_DOCUMENT, UNSUPPORTED_SCHEMA, INVALID_MANIFEST }

fun importSnapshot(text: String): SnapshotImport =
    try {
        Json.decodeFromString<NominationArchive>(text).validate()
    } catch (_: SerializationException) {
        SnapshotImport.Rejected(ArchiveError.INVALID_DOCUMENT)
    } catch (_: IllegalArgumentException) {
        SnapshotImport.Rejected(ArchiveError.INVALID_DOCUMENT)
    }

private fun NominationArchive.validate(): SnapshotImport =
    when {
        schema != 1 -> SnapshotImport.Rejected(ArchiveError.UNSUPPORTED_SCHEMA)
        !validManifest() -> SnapshotImport.Rejected(ArchiveError.INVALID_MANIFEST)
        else -> compareManifest()
    }

private val sourceLink = Regex("""https://[A-Za-z0-9.-]+(?:/[^?\s]*)?""")

private fun NominationArchive.validManifest(): Boolean =
    sourceUrl.matches(sourceLink) &&
        expectedCategories.isDeclaredSet() &&
        expectedNominations.isDeclaredSet() &&
        expectedNominations.none(String::isBlank) &&
        snapshot.nominations.all { it.sourceUrl.matches(sourceLink) }

private fun <T> List<T>.isDeclaredSet(): Boolean = isNotEmpty() && size == distinct().size

private fun NominationArchive.compareManifest(): SnapshotImport {
    val categories = snapshot.categories.map { it.id }.toSet()
    val nominations = snapshot.nominations.map { it.id }.toSet()
    val expectedCategoryIds = expectedCategories.toSet()
    val expectedNominationIds = expectedNominations.toSet()
    if (categories == expectedCategoryIds && nominations == expectedNominationIds) {
        return SnapshotImport.Complete(snapshot, sourceUrl)
    }
    return SnapshotImport.Incomplete(
        sourceUrl,
        (expectedCategoryIds - categories).sortedBy(CategoryId::value),
        (categories - expectedCategoryIds).sortedBy(CategoryId::value),
        (expectedNominationIds - nominations).sorted(),
        (nominations - expectedNominationIds).sorted(),
    )
}
