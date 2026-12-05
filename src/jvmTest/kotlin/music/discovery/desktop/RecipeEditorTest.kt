package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Classification
import music.discovery.Edition
import music.discovery.Entry
import music.discovery.Grouping
import music.discovery.Limit
import music.discovery.Nomination
import music.discovery.Parent
import music.discovery.Snapshot
import music.discovery.provider.NominationArchive
import music.discovery.recipeJson
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private val parent = CategoryId("fixture-field")
private val old = CategoryId("fixture-category")
private val next = CategoryId("fixture-next-category")

class RecipeEditorTest {
    @Test
    fun savedEditsSurviveReopeningAndStaleIDsRequireExplicitRemoval() =
        runTest {
            inTemporaryLibrary { path ->
                val firstArchive = makeArchive(path, "edition-one", old)
                val nextArchive = makeArchive(path, "edition-two", next)
                val library = DesktopRecipeLibrary(path)
                val first =
                    MachineStore(
                        recipeEditorMachine(RecipeArchiveFile { readRecipeArchive(firstArchive) }, library),
                        EditorPhase.Ready(),
                        this,
                        coroutineContext = StandardTestDispatcher(testScheduler),
                    )
                try {
                    first.dispatchAndAwait(EditorAction.Open)
                    first.state.first { it.context.readyDraft()?.notice == RecipeNotice.Imported }
                    first.dispatchAndAwait(RecipeEdit.Title("My selection"))
                    first.dispatchAndAwait(RecipeEdit.Top(4))
                    first.dispatchAndAwait(RecipeEdit.Group(Grouping.CATEGORY))
                    first.dispatchAndAwait(RecipeEdit.Cap(Limit.Maximum(50)))
                    first.dispatchAndAwait(RecipeEdit.Toggle(old))
                    first.dispatchAndAwait(EditorAction.Save)
                    first.state.first { it.context.readyDraft()?.notice == RecipeNotice.Saved }
                } finally {
                    first.close()
                }

                val restored = assertIs<SavedRecipe.Existing>(DesktopRecipeLibrary(path).previous()).value
                assertEquals("My selection", restored.titlePrefix)
                assertEquals(4, restored.topN)
                assertEquals(Grouping.CATEGORY, restored.grouping)
                assertEquals(Limit.Maximum(50), restored.limit)
                assertEquals(setOf(old), restored.excluded)

                val nextFile = RecipeArchiveFile { readRecipeArchive(nextArchive) }
                val reopened =
                    MachineStore(
                        recipeEditorMachine(nextFile, DesktopRecipeLibrary(path)),
                        EditorPhase.Ready(),
                        this,
                        coroutineContext = StandardTestDispatcher(testScheduler),
                    )
                try {
                    reopened.dispatchAndAwait(EditorAction.Open)
                    val imported = reopened.state.first { it.context.readyDraft()?.notice == RecipeNotice.Imported }
                    val draft = assertIs<EditorContent.Draft>(imported.context.readyDraft()).value
                    assertEquals(setOf(old), draft.selection.stale)
                    reopened.dispatchAndAwait(EditorAction.Save)
                    val untouched = assertIs<SavedRecipe.Existing>(DesktopRecipeLibrary(path).previous()).value
                    assertEquals("edition-one", untouched.edition.id)
                    reopened.dispatchAndAwait(RecipeEdit.DropMissing)
                    reopened.dispatchAndAwait(EditorAction.Save)
                    reopened.state.first { it.context.readyDraft()?.notice == RecipeNotice.Saved }
                    val updated = assertIs<SavedRecipe.Existing>(DesktopRecipeLibrary(path).previous()).value
                    assertEquals("edition-two", updated.edition.id)
                    assertEquals(emptySet(), updated.excluded)
                } finally {
                    reopened.close()
                }
            }
        }
}

private fun EditorPhase.readyDraft(): EditorContent.Draft? {
    val ready = this as? EditorPhase.Ready
    return ready?.content as? EditorContent.Draft
}

private fun makeArchive(
    database: Path,
    id: String,
    child: CategoryId,
): Path {
    val field = Category(parent, Parent.Root, "Fixture field")
    val category = Category(child, Parent.Child(parent), "Fixture category")
    val categories = listOf(field, category)
    val edition = Edition("synthetic", id, "2026-12-05")
    val source = "https://example.invalid/fixture"
    val entry = Nomination("sample", child, source, Classification.Review("fixture"), Entry.Unresolved("fixture"))
    val snapshot = Snapshot(edition, categories, listOf(entry))
    val archive = NominationArchive(1, source, categories.map { it.id }, listOf(entry.id), snapshot)
    return Files.writeString(database.resolveSibling("$id.json"), recipeJson.encodeToString(archive))
}

@OptIn(ExperimentalPathApi::class)
private suspend fun inTemporaryLibrary(work: suspend (Path) -> Unit) {
    val directory = createTempDirectory()
    try {
        work(directory.resolve("recipe.sqlite"))
    } finally {
        directory.deleteRecursively()
    }
}
