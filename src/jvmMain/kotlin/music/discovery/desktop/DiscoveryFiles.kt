package music.discovery.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import music.discovery.DiscoveryFormat
import music.discovery.DiscoveryReport
import music.discovery.InvalidCsv
import music.discovery.LocalPlaylist
import music.discovery.MAX_CATALOG_ROWS
import music.discovery.exportDiscovery
import music.discovery.readDiscoveryCsv
import java.awt.Component
import java.io.IOException
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal interface DiscoveryFiles {
    suspend fun importCsv(): CsvInput

    suspend fun save(report: DiscoveryReport): FileOutcome
}

internal sealed interface CsvInput {
    data object NoSelection : CsvInput

    data class Accepted(
        val playlist: LocalPlaylist,
    ) : CsvInput

    data class Rejected(
        val reason: InputProblem,
    ) : CsvInput
}

internal sealed interface InputProblem {
    data object Read : InputProblem

    data object Empty : InputProblem

    data object TooMany : InputProblem

    data class Malformed(
        val row: Int,
        val details: String,
    ) : InputProblem
}

internal sealed interface FileOutcome {
    data object NoSelection : FileOutcome

    data object Failed : FileOutcome

    data class Saved(
        val path: String,
    ) : FileOutcome
}

internal class DesktopDiscoveryFiles(
    private val owner: Component,
) : DiscoveryFiles {
    override suspend fun importCsv(): CsvInput {
        val selection =
            withContext(Dispatchers.Swing) {
                JFileChooser()
                    .apply {
                        dialogTitle = desktopText("openCsv")
                        fileFilter = FileNameExtensionFilter("CSV", "csv")
                    }.let { chooser ->
                        if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
                    }
            } ?: return CsvInput.NoSelection
        return withContext(Dispatchers.IO) {
            try {
                val parsed = readDiscoveryCsv(selection.toPath())
                when {
                    parsed.tracks.isEmpty() -> CsvInput.Rejected(InputProblem.Empty)
                    parsed.tracks.size > MAX_CATALOG_ROWS -> CsvInput.Rejected(InputProblem.TooMany)
                    else -> CsvInput.Accepted(parsed)
                }
            } catch (invalid: InvalidCsv) {
                CsvInput.Rejected(InputProblem.Malformed(invalid.row, invalid.message.orEmpty()))
            } catch (_: IOException) {
                CsvInput.Rejected(InputProblem.Read)
            } catch (_: IllegalArgumentException) {
                CsvInput.Rejected(InputProblem.Read)
            }
        }
    }

    override suspend fun save(report: DiscoveryReport): FileOutcome {
        val target = withContext(Dispatchers.Swing) { chooseOutput() } ?: return FileOutcome.NoSelection
        return withContext(Dispatchers.IO) {
            try {
                exportDiscovery(report, target, DiscoveryFormat.from(target))
                FileOutcome.Saved(target.toString())
            } catch (_: IOException) {
                FileOutcome.Failed
            } catch (_: IllegalArgumentException) {
                FileOutcome.Failed
            }
        }
    }

    private fun chooseOutput() =
        JFileChooser()
            .apply {
                dialogTitle = desktopText("save")
                fileFilter = FileNameExtensionFilter("CSV / JSON / ZIP", "csv", "json", "zip")
                selectedFile = java.io.File("discovery.zip")
            }.let { chooser ->
                if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) {
                    chooser.selectedFile?.toPath()
                } else {
                    null
                }
            }
}
