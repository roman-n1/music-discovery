package music.discovery.provider

import kotlinx.serialization.json.Json
import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Classification
import music.discovery.Edition
import music.discovery.Entry
import music.discovery.Nomination
import music.discovery.Parent
import music.discovery.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SnapshotImportTest {
    private val category = CategoryId("fixture/award")
    private val source = "https://example.invalid/snapshots/demo"
    private val nomination =
        Nomination(
            "n01",
            category,
            source,
            Classification.Review("Genre not verified"),
            Entry.Unresolved("No identity"),
        )
    private val snapshot =
        Snapshot(
            Edition("manual-fixture", "1", "2026-12-05T00:00:00Z"),
            listOf(Category(category, Parent.Root, "Award")),
            listOf(nomination),
        )

    @Test
    fun completeImportRetainsUnresolvedEntriesAndTheirProvenance() {
        val input = NominationArchive(1, source, listOf(category), listOf("n01"), snapshot)
        val result = assertIs<SnapshotImport.Complete>(importSnapshot(Json.encodeToString(input)))
        assertEquals(snapshot, result.snapshot)
        assertEquals(source, result.sourceUrl)
    }

    @Test
    fun missingUnexpectedOrMalformedDataIsNeverEmptySuccess() {
        val input = NominationArchive(1, source, listOf(category, CategoryId("absent")), listOf("n02"), snapshot)
        val result = assertIs<SnapshotImport.Incomplete>(importSnapshot(Json.encodeToString(input)))
        assertEquals(listOf(CategoryId("absent")), result.missingCategories)
        assertEquals(listOf("n02"), result.missingNominations)
        assertEquals(listOf("n01"), result.unexpectedNominations)
        assertIs<SnapshotImport.Rejected>(importSnapshot("[]"))
        val emptyManifest = input.copy(expectedNominations = emptyList())
        assertIs<SnapshotImport.Rejected>(importSnapshot(Json.encodeToString(emptyManifest)))
        assertIs<SnapshotImport.Rejected>(importSnapshot(Json.encodeToString(input.copy(schema = 2))))
    }
}
