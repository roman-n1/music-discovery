package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Classification
import music.discovery.Decision
import music.discovery.Edition
import music.discovery.Entry
import music.discovery.Evidence
import music.discovery.Metric
import music.discovery.Nomination
import music.discovery.Observation
import music.discovery.ObservationSource
import music.discovery.Outcome
import music.discovery.OutputCollision
import music.discovery.Parent
import music.discovery.Pick
import music.discovery.Playlist
import music.discovery.PlaylistPlan
import music.discovery.Recording
import music.discovery.RecordingId
import music.discovery.ReleaseEvidence
import music.discovery.Score
import music.discovery.Snapshot
import music.discovery.awards.AwardRunInput
import music.discovery.awards.AwardRunResult
import music.discovery.awards.AwardRunWorker
import music.discovery.exportZip
import music.discovery.provider.SnapshotImport
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull

private const val SOURCE = "https://example.invalid/fixture"
private const val ATTRIBUTION = "https://www.last.fm/music/Test"

class RecipeAwardFlowTest {
    @Test
    fun onlineApprovalAndPartialExportAreSeparateAndProduceADocumentedZip() =
        runTest {
            withAwardDirectory { directory ->
                val database = directory.resolve("input.sqlite")
                val zip = directory.resolve("result.zip")
                var providerCalls = 0
                val worker =
                    AwardRunWorker(backgroundScope, DesktopAwardJournal(database)) { input ->
                        providerCalls++
                        AwardRunResult.Ready(partialPlan(input))
                    }
                val files =
                    AwardZipFile {
                        exportZip(it, zip, OutputCollision.Reject)
                        FileOutcome.Saved(zip.toString())
                    }
                val loader = RecipeArchiveFile { RecipeLoad.Ready(archive()) }
                val library = DesktopRecipeLibrary(database)
                val store =
                    MachineStore(
                        recipeEditorMachine(loader, library, RecipeOnline.Available(worker, files)),
                        EditorPhase.Ready(),
                        this,
                        coroutineContext = StandardTestDispatcher(testScheduler),
                    )
                try {
                    store.dispatchAndAwait(EditorAction.Open)
                    store.state.first { (it.context as? EditorPhase.Ready)?.content is EditorContent.Draft }
                    store.dispatchAndAwait(AwardAction.Prepare)
                    assertIs<EditorPhase.Consent>(store.currentState.context)
                    assertEquals(0, providerCalls)
                    store.dispatchAndAwait(AwardAction.Approve)
                    store.state.first { it.context.previewStatus() == FileOutcome.NoSelection }
                    assertEquals(1, providerCalls)
                    store.dispatchAndAwait(AwardAction.Save)
                    assertFalse(Files.exists(zip))
                    store.dispatchAndAwait(AwardAction.SavePartial)
                    store.state.first { it.context.previewStatus() is FileOutcome.Saved }
                    verifyReport(zip)
                } finally {
                    store.close()
                }
            }
        }
}

private fun EditorPhase.previewStatus(): FileOutcome? {
    val ready = this as? EditorPhase.Ready
    return (ready?.content as? EditorContent.AwardPreview)?.export
}

private fun archive(): SnapshotImport.Complete {
    val category = CategoryId("fixture")
    val edition = Edition("synthetic", "sample", "2026-12-05")
    val eligibility = Classification.Review("Unresolved")
    val recorded = Entry.Unresolved("fixture")
    val candidate = Nomination("review", category, SOURCE, eligibility, recorded)
    return SnapshotImport.Complete(
        Snapshot(edition, listOf(Category(category, Parent.Root, "Example")), listOf(candidate)),
        SOURCE,
    )
}

private fun partialPlan(input: AwardRunInput): PlaylistPlan {
    val id = RecordingId("fixture", "track")
    val track = Recording(id, "Example", "Fixture Artist", "Album")
    val category =
        input.snapshot.categories
            .single()
            .id
    val metric = Metric("last.fm", "global-playcount")
    val source = ObservationSource.ProviderLink(ATTRIBUTION)
    val row = Observation(metric, id, 10, "fixture-timestamp", source)
    val evidence = Evidence("mock", category, SOURCE, "Ranked", ReleaseEvidence.NotApplicable, listOf(row))
    val pick = Pick(track, Score.Ranked(1.0), listOf(evidence))
    val unresolved = Decision(input.snapshot.nominations.single(), Outcome.UNRESOLVED, "No exact match")
    val list = Playlist("Synthetic preview", listOf(pick))
    return PlaylistPlan(input.recipe, listOf(list), listOf(unresolved), emptyList())
}

private fun verifyReport(path: Path) {
    ZipFile(path.toFile()).use { zip ->
        val report = assertNotNull(zip.getEntry("report.json"))
        val body = zip.getInputStream(report).bufferedReader().use { it.readText() }
        assertEquals(true, body.contains(ATTRIBUTION))
        assertEquals(true, body.contains("No exact match"))
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withAwardDirectory(work: suspend (Path) -> Unit) {
    val directory = createTempDirectory()
    try {
        work(directory)
    } finally {
        directory.deleteRecursively()
    }
}
