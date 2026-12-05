package music.discovery.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import music.discovery.OutputCollision
import music.discovery.PlaylistPlan
import music.discovery.exportZip
import java.awt.Component
import java.io.File
import java.io.IOException
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.io.path.extension

internal fun interface AwardZipFile {
    suspend fun save(plan: PlaylistPlan): FileOutcome
}

internal class DesktopAwardZipFile(
    private val owner: Component,
) : AwardZipFile {
    override suspend fun save(plan: PlaylistPlan): FileOutcome {
        val path = withContext(Dispatchers.Swing) { choose() } ?: return FileOutcome.NoSelection
        return withContext(Dispatchers.IO) {
            try {
                require(path.extension.equals("zip", ignoreCase = true))
                exportZip(plan, path, OutputCollision.Reject)
                FileOutcome.Saved(path.toString())
            } catch (_: IOException) {
                FileOutcome.Failed
            } catch (_: IllegalArgumentException) {
                FileOutcome.Failed
            }
        }
    }

    private fun choose(): Path? {
        val chooser = JFileChooser()
        chooser.dialogTitle = desktopText("awardZip")
        chooser.fileFilter = FileNameExtensionFilter("ZIP", "zip")
        chooser.selectedFile = File("awards.zip")
        return if (chooser.showSaveDialog(owner) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.toPath()
        } else {
            null
        }
    }
}
