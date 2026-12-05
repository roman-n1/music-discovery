package music.discovery

import io.ktor.client.engine.java.Java
import kotlinx.coroutines.runBlocking
import music.discovery.provider.MetaBrainzClient
import music.discovery.provider.OpenDiscovery
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.system.exitProcess

internal const val USER_AGENT = "MusicDiscovery/0.1 (https://github.com/roman-n1/music-discovery)"
private const val MAX_CSV_BYTES = 8 * 1024 * 1024

fun main(args: Array<String>) {
    val outcome =
        try {
            require(args.size == 2) { "Set -PcsvInput=INPUT.csv -PdiscoveryOutput=OUTPUT.csv|json|zip" }
            val source = readDiscoveryCsv(Path.of(args[0]))
            val output = Path.of(args[1])
            val format = DiscoveryFormat.from(output)
            require(!Files.exists(output)) { "Choose a new output file" }
            val terminal = DiscoveryTerminal(System.`in`.bufferedReader(), System.out)
            Java.create().use { engine ->
                MetaBrainzClient(engine, USER_AGENT).use { discovery ->
                    runBlocking {
                        runDiscoveryCli(source, discovery, terminal, { Instant.now().toString() }) { report ->
                            exportDiscovery(report, output, format)
                            terminal.line("Exported: $output")
                        }
                    }
                }
            }
        } catch (invalid: InvalidCsv) {
            System.err.println("CSV record ${invalid.row}: ${invalid.message}")
            DiscoveryOutcome.Failed
        } catch (invalid: IllegalArgumentException) {
            System.err.println(invalid.message)
            DiscoveryOutcome.Failed
        } catch (_: IOException) {
            System.err.println("Could not read the input or save the output")
            DiscoveryOutcome.Failed
        }
    if (outcome == DiscoveryOutcome.Failed) exitProcess(2)
}

internal fun readDiscoveryCsv(input: Path): LocalPlaylist {
    val bytes = Files.newInputStream(input).use { it.readNBytes(MAX_CSV_BYTES + 1) }
    require(bytes.size <= MAX_CSV_BYTES) { "CSV input is limited to 8 MiB" }
    return parseLocalCsv(bytes.decodeToString(throwOnInvalidSequence = true))
}

internal suspend fun runDiscoveryCli(
    source: LocalPlaylist,
    discovery: OpenDiscovery,
    terminal: DiscoveryTerminal,
    now: () -> String,
    save: (DiscoveryReport) -> Unit,
): DiscoveryOutcome {
    terminal.showInput(source)
    return when {
        source.tracks.isEmpty() -> {
            terminal.line("No accepted records. No requests sent.")
            DiscoveryOutcome.Failed
        }

        source.tracks.size > MAX_CATALOG_ROWS -> {
            terminal.line("This CLI run accepts at most $MAX_CATALOG_ROWS tracks. No requests sent.")
            DiscoveryOutcome.Failed
        }

        !terminal.confirm("Send accepted titles, artists and any album names to MusicBrainz? [yes/no]") -> {
            DiscoveryOutcome.Cancelled
        }

        else -> {
            reviewAndExport(source, discovery, terminal, now, save)
        }
    }
}
