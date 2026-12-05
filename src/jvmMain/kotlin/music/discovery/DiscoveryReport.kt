package music.discovery

import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.extension

@Serializable
internal data class DiscoveryReport(
    val tracks: List<DiscoveredTrack>,
    val omitted: List<OmittedCsvTrack>,
    val rejected: List<RejectedCsvRow>,
    val duplicateCandidates: List<List<Int>>,
    val schema: Int = 1,
    val catalog: String = "MusicBrainz",
    val evidence: String = "ListenBrainz",
)

@Serializable
internal data class OmittedCsvTrack(
    val track: LocalTrack,
    val reason: OmittedReason,
)

@Serializable
internal enum class OmittedReason { NoCandidate, Skipped }

internal enum class DiscoveryFormat {
    Csv,
    Json,
    Zip,
    ;

    companion object {
        fun from(path: Path): DiscoveryFormat =
            entries.firstOrNull { it.name.equals(path.extension, ignoreCase = true) }
                ?: throw IllegalArgumentException("Output must end in .csv, .json or .zip")
    }
}

@Serializable
private data class DiscoveryManifest(
    val selected: Int,
    val omitted: Int,
    val rejected: Int,
    val sha256: Map<String, String>,
    val schema: Int = 1,
)

internal fun exportDiscovery(
    report: DiscoveryReport,
    output: Path,
    format: DiscoveryFormat,
) {
    require(!Files.exists(output)) { "Choose a new output file" }
    val csv =
        encodePlaylistCsv(
            report.tracks.map {
                val source = it.confirmed.source
                listOf(it.confirmed.recording.title, it.confirmed.recording.artistCredit, source.album)
            },
        ).encodeToByteArray()
    val json = recipeJson.encodeToString(report).encodeToByteArray()
    when (format) {
        DiscoveryFormat.Csv -> atomicWrite(output, OutputCollision.Reject) { Files.write(it, csv) }
        DiscoveryFormat.Json -> atomicWrite(output, OutputCollision.Reject) { Files.write(it, json) }
        DiscoveryFormat.Zip -> writeDiscoveryZip(output, report, csv, json)
    }
}

private fun writeDiscoveryZip(
    output: Path,
    report: DiscoveryReport,
    csv: ByteArray,
    json: ByteArray,
) {
    val members = linkedMapOf("playlist.csv" to csv, "report.json" to json)
    val hashes =
        members.mapValues { (_, bytes) ->
            MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        }
    val manifest = DiscoveryManifest(report.tracks.size, report.omitted.size, report.rejected.size, hashes)
    members["manifest.json"] = recipeJson.encodeToString(manifest).encodeToByteArray()
    writeZip(output, members, OutputCollision.Reject)
}
