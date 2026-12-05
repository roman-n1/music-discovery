package music.discovery

import music.discovery.provider.SnapshotImport
import music.discovery.provider.importSnapshot
import java.nio.file.Files
import java.nio.file.Path

fun main(args: Array<String>) {
    require(args.size == 1) { "Set the input with -Psnapshot=FILE.json" }
    when (val result = importSnapshot(Files.readString(Path.of(args.single())))) {
        is SnapshotImport.Complete -> {
            val snapshot = result.snapshot
            println("Source: ${result.sourceUrl}")
            val counts = "${snapshot.categories.size} categories, ${snapshot.nominations.size} nominations"
            println("Complete against manifest: $counts")
        }

        is SnapshotImport.Incomplete -> {
            val missing = result.missingCategories.map { it.value } + result.missingNominations
            val unexpected = result.unexpectedCategories.map { it.value } + result.unexpectedNominations
            error("Incomplete source: missing=$missing; unexpected=$unexpected")
        }

        is SnapshotImport.Rejected -> {
            error("Snapshot rejected: ${result.reason}")
        }
    }
}
