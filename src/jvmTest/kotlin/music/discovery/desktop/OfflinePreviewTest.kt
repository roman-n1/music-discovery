package music.discovery.desktop

import actron.statechart.machine.MachineStore
import actron.test.dispatchAndAwait
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class OfflinePreviewTest {
    @Test
    fun bundledDemoPreviewsAndExportsOnlyAfterSave() =
        runTest {
            val store =
                MachineStore(
                    previewMachine(DemoPreview()),
                    PreviewState.Empty,
                    this,
                    coroutineContext = StandardTestDispatcher(testScheduler),
                )
            try {
                store.dispatchAndAwait(PreviewAction.Save)
                assertEquals(PreviewState.Empty, store.currentState.context)

                store.dispatchAndAwait(PreviewAction.Generate)
                val generated = store.state.first { it.context is PreviewState.Ready }
                val ready = assertIs<PreviewState.Ready>(generated.context)
                assertEquals(4, ready.plan.entryCount)
                assertEquals(ExportStatus.NotSaved, ready.export)

                store.dispatchAndAwait(PreviewAction.Save)
                val saved = store.state.first { (it.context as? PreviewState.Ready)?.export is ExportStatus.Saved }
                val exported = assertIs<ExportStatus.Saved>(assertIs<PreviewState.Ready>(saved.context).export)
                val path = Path.of(exported.path)
                try {
                    ZipFile(path.toFile()).use { zip ->
                        assertNotNull(zip.getEntry("manifest.json"))
                        assertNotNull(zip.getEntry("report.json"))
                    }
                } finally {
                    Files.delete(path)
                    Files.delete(path.parent)
                }
            } finally {
                store.close()
            }
        }
}
