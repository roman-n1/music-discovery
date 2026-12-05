package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import music.discovery.DiscoveryFormat
import music.discovery.DiscoveryReport
import music.discovery.exportDiscovery
import music.discovery.parseLocalCsv
import music.discovery.provider.CatalogQuery
import music.discovery.provider.ListenCounts
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import music.discovery.provider.RetryHint
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipFile
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val live = RecordingMbid("11111111-0000-0000-0000-000000000000")
private val studio = RecordingMbid("22222222-0000-0000-0000-000000000000")
private val candidates =
    listOf(
        RecordingCandidate(live, "Second", "Sample Artist", "live", listOf("Concert")),
        RecordingCandidate(studio, "Second", "Sample Artist", "studio", listOf("Album")),
    )

private class ScenarioProviders : OpenDiscovery {
    val queries = mutableListOf<String>()
    val counts = mutableListOf<List<RecordingMbid>>()

    override suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>> {
        queries += query.title
        return PublicRead.Available(if (query.title == "First") emptyList() else candidates)
    }

    override suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>> {
        counts += confirmed
        return if (counts.size == 1) {
            PublicRead.Unavailable
        } else {
            PublicRead.Available(mapOf(studio to ListenCounts.Observed(0, 0)))
        }
    }

    override fun close() = Unit
}

private class ScenarioFiles(
    private val destination: Path,
) : DiscoveryFiles {
    override suspend fun importCsv(): CsvInput =
        CsvInput.Accepted(parseLocalCsv("title,artist\nFirst,Sample Artist\nSecond,Sample Artist\nRejected,\n"))

    override suspend fun save(report: DiscoveryReport): FileOutcome {
        exportDiscovery(report, destination, DiscoveryFormat.Zip)
        return FileOutcome.Saved(destination.toString())
    }
}

class OnlineDiscoveryTest {
    @Test
    fun defaultRouteRetainsConsentAndExportsSelectedVersionOnlyAfterExplicitSave() =
        runBlocking {
            withContext(Dispatchers.Swing) {
                withTimeout(10_000) { verifyDesktopRun() }
            }
        }

    @Test
    fun savedDraftRestoresAcrossRootsWithoutReplayingNetworkConsent() =
        runBlocking {
            withContext(Dispatchers.Swing) {
                withTimeout(10_000) { verifyDraftAcrossRoots() }
            }
        }

    @Test
    fun retryKeepsCatalogPositionAndRejectsStaleResultAfterCancellation() =
        runTest {
            val directory = createTempDirectory()
            val now = Instant.parse("2026-12-05T00:00:00Z")
            var current = now
            val providers = SuspendedCatalog()
            val store =
                MachineStore(
                    discoveryMachine(
                        ScenarioFiles(directory.resolve("report.zip")),
                        providers,
                        DesktopDraftStore(directory.resolve("library.sqlite")),
                    ) {
                        current
                    },
                    DiscoveryState.Start,
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(DiscoveryAction.OpenCsv)
                store.state.first { it.context is DiscoveryState.CatalogConsent }
                store.dispatchAndAwait(DiscoveryAction.ApproveCatalog)
                val failed = store.state.first { it.context is DiscoveryState.CatalogFailed }
                assertEquals(1, assertIs<DiscoveryState.CatalogFailed>(failed.context).session.completed)
                store.dispatchAndAwait(DiscoveryAction.Retry)
                assertEquals(failed.context, store.currentState.context)

                current = now.plusSeconds(20)
                store.dispatchAndAwait(DiscoveryAction.Retry)
                val original = assertIs<DiscoveryState.LookingUp>(store.currentState.context)
                providers.started.await()
                store.dispatchAndAwait(DiscoveryAction.CancelLookup)
                providers.cancelled.await()
                store.dispatchAndAwait(DiscoveryAction.ApproveCatalog)
                val resumed = assertIs<DiscoveryState.LookingUp>(store.currentState.context)
                assertEquals(1, resumed.session.completed)

                store.dispatchAndAwait(DiscoveryAction.CatalogRead(original.request, PublicRead.Available(candidates)))
                assertEquals(resumed, store.currentState.context)
                assertFalse(Files.exists(directory.resolve("report.zip")))
            } finally {
                store.close()
                Files.delete(directory)
            }
        }
}

private class SuspendedCatalog : OpenDiscovery {
    private var requests = 0
    val started = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()

    override suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>> =
        when (requests++) {
            0 -> {
                PublicRead.Available(emptyList())
            }

            1 -> {
                PublicRead.Throttled(RetryHint.Seconds(20))
            }

            2 -> {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }

            else -> {
                awaitCancellation()
            }
        }

    override suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>> =
        error("Counts not authorized")

    override fun close() = Unit
}

private suspend fun verifyDesktopRun() {
    val directory = createTempDirectory()
    val destination = directory.resolve("report.zip")
    val lifecycle = LifecycleRegistry()
    val providers = ScenarioProviders()
    val drafts = DesktopDraftStore(directory.resolve("library.sqlite"))
    val root = discoveryRoot(lifecycle, ScenarioFiles(destination), providers, drafts)
    lifecycle.resume()
    try {
        val screen = assertIs<DesktopChild.Discovery>(root.stack.value.active.instance).component
        screen.press(screen.await<DiscoveryState.Start>(), DiscoveryAction.OpenCsv)
        val consent = screen.await<DiscoveryState.CatalogConsent>()
        assertTrue(providers.queries.isEmpty())

        root.showIntegrations()
        assertIs<DesktopChild.Integrations>(root.stack.value.active.instance)
        root.backToDiscovery()
        val returned = assertIs<DesktopChild.Discovery>(root.stack.value.active.instance).component
        assertEquals(consent, returned.await<DiscoveryState.CatalogConsent>())

        returned.press(consent, DiscoveryAction.ApproveCatalog)
        val review = returned.await<DiscoveryState.Review>()
        assertEquals(listOf("First", "Second"), providers.queries)
        returned.press(review, DiscoveryAction.Select(review.request, studio))
        val countConsent = returned.await<DiscoveryState.CountConsent>()
        assertTrue(providers.counts.isEmpty())
        returned.press(countConsent, DiscoveryAction.ApproveCounts)
        val failed = returned.await<DiscoveryState.CountsFailed>()
        assertFalse(Files.exists(destination))
        returned.press(failed, DiscoveryAction.Retry)
        val preview = returned.await<DiscoveryState.Preview>()
        assertEquals(listOf(listOf(studio), listOf(studio)), providers.counts)
        assertEquals(
            ListenCounts.Observed(0, 0),
            preview.report.tracks
                .single()
                .evidence,
        )
        assertEquals(
            2,
            preview.report.omitted
                .single()
                .track.row,
        )
        assertEquals(
            4,
            preview.report.rejected
                .single()
                .row,
        )
        assertFalse(Files.exists(destination))
        returned.press(preview, DiscoveryAction.Save)
        returned.state.first { (it.context as? DiscoveryState.Preview)?.outcome is FileOutcome.Saved }
        assertOnlyStudioWasExported(destination)
    } finally {
        lifecycle.destroy()
        Files.deleteIfExists(destination)
        Files.delete(directory)
    }
}

@OptIn(ExperimentalPathApi::class)
private suspend fun verifyDraftAcrossRoots() {
    val directory = createTempDirectory()
    val files = ScenarioFiles(directory.resolve("report.zip"))
    val drafts = DesktopDraftStore(directory.resolve("library.sqlite"))
    val firstProviders = ScenarioProviders()
    try {
        withDiscoveryRoot(files, firstProviders, drafts) { screen ->
            screen.press(screen.await<DiscoveryState.Start>(), DiscoveryAction.OpenCsv)
            screen.press(screen.await<DiscoveryState.CatalogConsent>(), DiscoveryAction.ApproveCatalog)
            val review = screen.await<DiscoveryState.Review>()
            screen.press(review, DiscoveryAction.Select(review.request, studio))
            screen.press(screen.await<DiscoveryState.CountConsent>(), DiscoveryAction.SaveDraft)
            screen.await<DraftScreen.SavedDraft>()
            assertTrue(firstProviders.counts.isEmpty())
        }
        val secondProviders = ScenarioProviders()
        withDiscoveryRoot(files, secondProviders, drafts) { screen ->
            screen.press(screen.await<DiscoveryState.Start>(), DiscoveryAction.LoadDraft)
            screen.press(screen.await<DraftScreen.SavedDraft>(), DiscoveryAction.ContinueDraft)
            val consent = screen.await<DiscoveryState.CountConsent>()
            assertEquals(
                studio,
                consent.session.confirmed
                    .single()
                    .recording.id,
            )
            assertTrue(secondProviders.queries.isEmpty())
            assertTrue(secondProviders.counts.isEmpty())
        }
    } finally {
        directory.deleteRecursively()
    }
}

private suspend fun withDiscoveryRoot(
    files: DiscoveryFiles,
    providers: OpenDiscovery,
    drafts: DraftStore,
    verify: suspend (DiscoveryComponent) -> Unit,
) {
    val lifecycle = LifecycleRegistry()
    val root = discoveryRoot(lifecycle, files, providers, drafts)
    lifecycle.resume()
    try {
        val screen = assertIs<DesktopChild.Discovery>(root.stack.value.active.instance).component
        verify(screen)
    } finally {
        lifecycle.destroy()
    }
}

private fun discoveryRoot(
    lifecycle: LifecycleRegistry,
    files: DiscoveryFiles,
    providers: OpenDiscovery,
    drafts: DraftStore,
): DesktopRoot =
    DesktopRoot(
        DefaultComponentContext(lifecycle),
        files,
        providers,
        drafts,
        LastFmActions { LastFmStatus.NotConfigured },
        SpotifyPorts(SpotifyActions { SpotifyLinkStatus.Missing }),
        RecipePorts(RecipeArchiveFile { RecipeLoad.Cancelled }, AbsentRecipeLibrary),
    )

private fun assertOnlyStudioWasExported(destination: Path) {
    ZipFile(destination.toFile()).use { zip ->
        val report = zip.getInputStream(zip.getEntry("report.json")).bufferedReader().use { it.readText() }
        assertTrue(studio.value in report)
        assertFalse(live.value in report)
    }
}

private fun DiscoveryComponent.press(
    state: DiscoveryState,
    action: DiscoveryAction,
) {
    dispatch(
        state
            .toView()
            .buttons
            .single { it.action == action }
            .action,
    )
}

private suspend inline fun <reified S : DiscoveryState> DiscoveryComponent.await(): S {
    val snapshot = state.first { it.context is S }
    return assertIs<S>(snapshot.context)
}

private object AbsentRecipeLibrary : RecipeLibrary {
    override suspend fun previous(): SavedRecipe = SavedRecipe.Absent

    override suspend fun save(recipe: music.discovery.Recipe): RecipeWrite = error("Recipe writing was not expected")
}
