package music.discovery

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val recipeJson =
    Json {
        prettyPrint = true
        encodeDefaults = true
    }

@Serializable
private data class Manifest(
    val schema: Int,
    val status: String,
    val recipe: Recipe,
    val playlists: Int,
    val playlistEntries: Int,
    val uniqueRecordings: Int,
    val nominations: Int,
    val unresolved: Int,
    val sha256: Map<String, String>,
)

fun exportZip(
    plan: PlaylistPlan,
    destination: Path,
) = exportZip(plan, destination, OutputCollision.Replace)

internal fun exportZip(
    plan: PlaylistPlan,
    destination: Path,
    collision: OutputCollision,
) {
    val artifacts = linkedMapOf<String, ByteArray>()
    plan.playlists.forEachIndexed { index, playlist ->
        val slug =
            playlist.title
                .replace(Regex("[^\\p{L}\\p{N}-]+"), "-")
                .trim('-')
                .take(64)
        val filename = "playlists/${(index + 1).toString().padStart(3, '0')}-${slug.ifEmpty { "playlist" }}.csv"
        artifacts[filename] = csv(playlist).encodeToByteArray()
    }
    artifacts["report.json"] = recipeJson.encodeToString(plan).encodeToByteArray()
    val status = if (plan.partial) "partial" else "complete"
    artifacts["report.md"] =
        buildString {
            appendLine("# Music Discovery report ($status)")
            appendLine()
            appendLine("- Source: ${plan.recipe.edition.source} / ${plan.recipe.edition.id}")
            appendLine("- Selected nominations: ${plan.decisions.size}")
            appendLine("- Playlist entries: ${plan.entryCount}")
            appendLine("- Unique tracks: ${plan.uniqueTrackCount}")
            appendLine("- Unresolved nominations: ${plan.unresolvedCount}")
            appendLine("- Stale categories: ${plan.staleCategories.joinToString { it.value }}")
            appendLine()
            plan.decisions.forEach { appendLine("- ${it.nomination.id}: ${it.outcome}: ${it.reason}") }
        }.encodeToByteArray()
    val manifest =
        Manifest(
            1,
            status,
            plan.recipe,
            plan.playlists.size,
            plan.entryCount,
            plan.uniqueTrackCount,
            plan.decisions.size,
            plan.unresolvedCount,
            artifacts.mapValues { (_, bytes) -> MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() },
        )
    artifacts["manifest.json"] = recipeJson.encodeToString(manifest).encodeToByteArray()
    writeZip(destination, artifacts, collision)
}

internal fun writeZip(
    destination: Path,
    artifacts: Map<String, ByteArray>,
    collision: OutputCollision = OutputCollision.Replace,
) {
    atomicWrite(destination, collision) { temporary ->
        ZipOutputStream(Files.newOutputStream(temporary)).use { zip ->
            artifacts.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}

private const val CSV_SPECIAL = ",\"\r\n"

internal fun csv(playlist: Playlist): String =
    encodePlaylistCsv(
        playlist.tracks.map { track ->
            val recording = track.recording
            listOf(recording.title, recording.artist, recording.album)
        },
    )

internal fun encodePlaylistCsv(records: List<List<String>>): String =
    buildString {
        append("title,artist,album\r\n")
        records.forEach { fields ->
            append(
                fields.joinToString(",") { value ->
                    if (value.any { it in CSV_SPECIAL }) {
                        "\"" + value.replace("\"", "\"\"") + "\""
                    } else {
                        value
                    }
                },
            )
            append("\r\n")
        }
    }

internal enum class OutputCollision { Replace, Reject }

internal fun atomicWrite(
    destination: Path,
    collision: OutputCollision = OutputCollision.Replace,
    write: (Path) -> Unit,
) {
    val target = destination.toAbsolutePath()
    val parent = requireNotNull(target.parent)
    Files.createDirectories(parent)
    val temporary = Files.createTempFile(parent, ".music-discovery-", ".tmp")
    try {
        write(temporary)
        when (collision) {
            OutputCollision.Replace -> Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
            OutputCollision.Reject -> publishNewFile(target, temporary)
        }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

// A same-directory hard link publishes a complete file and never replaces a concurrent writer.
private fun publishNewFile(
    target: Path,
    temporary: Path,
) {
    try {
        Files.createLink(target, temporary)
    } catch (unsupported: UnsupportedOperationException) {
        throw IOException("This filesystem cannot publish a new output safely", unsupported)
    }
}
