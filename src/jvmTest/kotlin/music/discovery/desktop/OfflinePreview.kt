package music.discovery.desktop

import actron.core.Action
import actron.statechart.machine.DefinitionId
import actron.statechart.machine.DefinitionVersion
import actron.statechart.machine.screenMachine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import music.discovery.PlaylistPlan
import music.discovery.exportZip
import music.discovery.planArchive
import java.io.IOException
import java.nio.file.Files

internal interface OfflinePreview {
    suspend fun preview(): PlaylistPlan

    suspend fun export(plan: PlaylistPlan): String
}

internal class DemoPreview : OfflinePreview {
    override suspend fun preview(): PlaylistPlan =
        withContext(Dispatchers.IO) {
            planArchive(readDemo("nomination-archive.json"), readDemo("recipe.json"), readDemo("observations.json"))
        }

    override suspend fun export(plan: PlaylistPlan): String =
        withContext(Dispatchers.IO) {
            check(!plan.partial) { "The synthetic demo must be complete" }
            val folder = Files.createTempDirectory("music-discovery-")
            val file = folder.resolve("discovery.zip")
            exportZip(plan, file)
            file.toString()
        }

    private fun readDemo(file: String): String =
        requireNotNull(javaClass.getResourceAsStream("/demo/$file")) { "Missing bundled synthetic fixture" }
            .bufferedReader()
            .use { it.readText() }
}

internal sealed interface PreviewState {
    data object Empty : PreviewState

    data object Loading : PreviewState

    data object Unavailable : PreviewState

    data class Ready(
        val plan: PlaylistPlan,
        val export: ExportStatus = ExportStatus.NotSaved,
    ) : PreviewState

    data class Saving(
        val plan: PlaylistPlan,
    ) : PreviewState
}

internal sealed interface ExportStatus {
    data object NotSaved : ExportStatus

    data object Failed : ExportStatus

    data class Saved(
        val path: String,
    ) : ExportStatus
}

internal sealed interface PreviewAction : Action {
    data object Generate : PreviewAction

    data object Cancel : PreviewAction

    data object Save : PreviewAction

    data class Generated(
        val plan: PlaylistPlan,
    ) : PreviewAction

    data object ReadFailed : PreviewAction

    data class Exported(
        val result: ExportStatus,
    ) : PreviewAction
}

internal fun previewMachine(source: OfflinePreview) =
    screenMachine<PreviewState, PreviewAction, Nothing>(
        id = DefinitionId("offline-preview"),
        version = DefinitionVersion("1"),
        initial = PreviewState.Empty,
    ) {
        state<PreviewState.Empty> {
            on<PreviewAction.Generate> { target { PreviewState.Loading } }
        }
        state<PreviewState.Loading> {
            onEnter {
                val result =
                    try {
                        PreviewAction.Generated(source.preview())
                    } catch (_: IOException) {
                        PreviewAction.ReadFailed
                    } catch (_: IllegalArgumentException) {
                        PreviewAction.ReadFailed
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: IllegalStateException) {
                        PreviewAction.ReadFailed
                    }
                dispatch(result)
            }
            on<PreviewAction.Generated> { target { action -> PreviewState.Ready(action.plan) } }
            on<PreviewAction.Cancel> { target { PreviewState.Empty } }
            on<PreviewAction.ReadFailed> { target { PreviewState.Unavailable } }
        }
        state<PreviewState.Ready> {
            on<PreviewAction.Generate> { target { PreviewState.Loading } }
            on<PreviewAction.Save> {
                guard { !(state as PreviewState.Ready).plan.partial }
                target { PreviewState.Saving((state as PreviewState.Ready).plan) }
            }
        }
        state<PreviewState.Saving> {
            onEnter {
                val result =
                    try {
                        ExportStatus.Saved(source.export((state as PreviewState.Saving).plan))
                    } catch (_: IOException) {
                        ExportStatus.Failed
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: IllegalStateException) {
                        ExportStatus.Failed
                    }
                dispatch(PreviewAction.Exported(result))
            }
            on<PreviewAction.Exported> {
                target { action -> PreviewState.Ready((state as PreviewState.Saving).plan, action.result) }
            }
        }
        state<PreviewState.Unavailable> {
            on<PreviewAction.Generate> { target { PreviewState.Loading } }
        }
    }
