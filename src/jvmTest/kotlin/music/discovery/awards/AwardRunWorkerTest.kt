package music.discovery.awards

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import music.discovery.Category
import music.discovery.CategoryId
import music.discovery.Edition
import music.discovery.Metric
import music.discovery.Parent
import music.discovery.Recipe
import music.discovery.Snapshot
import music.discovery.WeightedMetric
import music.discovery.desktop.DesktopAwardJournal
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals

private val category = CategoryId("fixture")
private val edition = Edition("synthetic", "sample", "2026-12-05")
private val snapshot = Snapshot(edition, listOf(Category(category, Parent.Root, "Example")), emptyList())
private val metric = WeightedMetric(Metric("last.fm", "global-playcount"))
private val recipe = Recipe(edition, "Fixture", setOf(category), metrics = listOf(metric))
private val request = AwardRunInput(snapshot, recipe, "https://example.invalid/fixture")

@OptIn(ExperimentalCoroutinesApi::class)
class AwardRunWorkerTest {
    @Test
    fun losingTheScreenWaiterDoesNotCancelOrDuplicateAnAppOwnedRun() =
        runTest {
            withTemporaryJournal { journal ->
                val started = CompletableDeferred<Unit>()
                val finish = CompletableDeferred<Unit>()
                var requests = 0
                val worker =
                    AwardRunWorker(backgroundScope, journal) { input ->
                        assertEquals(AwardInputRead.Found(input), journal.previous())
                        requests++
                        started.complete(Unit)
                        finish.await()
                        AwardRunResult.Unavailable
                    }
                val oldScreen = async { worker.start(request) }
                started.await()
                oldScreen.cancelAndJoin()
                assertEquals(1, requests)
                val returned = async { worker.resume() }
                runCurrent()
                finish.complete(Unit)
                assertEquals(AwardRunResult.Unavailable, returned.await())
                assertEquals(1, requests)
            }
        }

    @Test
    fun restoringSavedInputsDoesNotUseAProviderUntilTheUserResumes() =
        runTest {
            withTemporaryJournal { journal ->
                assertEquals(AwardInputWrite.Saved, journal.remember(request))
                var requests = 0
                val worker =
                    AwardRunWorker(backgroundScope, journal) {
                        requests++
                        AwardRunResult.Unavailable
                    }
                assertEquals(AwardInputRead.Found(request), worker.previousInput())
                assertEquals(0, requests)
                assertEquals(AwardRunResult.Unavailable, worker.resume())
                assertEquals(1, requests)
            }
        }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun withTemporaryJournal(work: suspend (AwardRunJournal) -> Unit) {
    val folder = createTempDirectory()
    try {
        val path: Path = folder.resolve("award.sqlite")
        work(DesktopAwardJournal(path))
    } finally {
        folder.deleteRecursively()
    }
}
