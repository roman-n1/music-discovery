package music.discovery

import kotlinx.serialization.Serializable

@Serializable
internal data class LocalTrack(
    val row: Int,
    val title: String,
    val artist: String,
    val album: String,
)

@Serializable
internal enum class CsvProblem { WrongColumnCount, MissingTitleOrArtist }

@Serializable
internal data class RejectedCsvRow(
    val row: Int,
    val problem: CsvProblem,
)

@Serializable
internal data class LocalPlaylist(
    val tracks: List<LocalTrack>,
    val rejected: List<RejectedCsvRow>,
    val duplicateCandidates: List<List<Int>>,
)

internal class InvalidCsv(
    val row: Int,
    message: String,
) : IllegalArgumentException(message)

internal fun parseLocalCsv(text: String): LocalPlaylist {
    val records = CsvReader(text.removePrefix("\uFEFF")).read()
    val header = records.firstOrNull().orEmpty().map { it.trim().lowercase() }
    val required = setOf("title", "artist")
    val allowed = required + "album"
    if (!header.containsAll(required) || header.any { it !in allowed } || header.distinct() != header) {
        throw InvalidCsv(1, "Expected unique title and artist columns, optionally album")
    }
    val title = header.indexOf("title")
    val artist = header.indexOf("artist")
    val album = header.indexOf("album")
    val tracks = mutableListOf<LocalTrack>()
    val rejected = mutableListOf<RejectedCsvRow>()
    records.drop(1).forEachIndexed { index, fields ->
        val row = index + 2
        when {
            fields.size != header.size -> {
                rejected += RejectedCsvRow(row, CsvProblem.WrongColumnCount)
            }

            fields[title].isBlank() || fields[artist].isBlank() -> {
                rejected += RejectedCsvRow(row, CsvProblem.MissingTitleOrArtist)
            }

            else -> {
                tracks += LocalTrack(row, fields[title], fields[artist], fields.getOrElse(album) { "" })
            }
        }
    }
    val duplicates =
        tracks
            .groupBy { track -> listOf(track.artist, track.title).map { it.trim().lowercase() } }
            .values
            .filter { it.size > 1 }
            .map { group -> group.map { it.row } }
    return LocalPlaylist(tracks, rejected, duplicates)
}

private const val MAX_RECORDS = 10_001
private const val MAX_FIELDS = 64

private class CsvReader(
    private val text: String,
) {
    private var offset = 0
    private var row = 1

    fun read(): List<List<String>> =
        buildList {
            while (offset < text.length) {
                if (row > MAX_RECORDS) throw InvalidCsv(row, "CSV has more than 10,000 data records")
                add(record())
                row++
            }
        }

    private fun record(): List<String> =
        buildList {
            add(field())
            while (consume(',')) {
                if (size >= MAX_FIELDS) throw InvalidCsv(row, "CSV record has more than 64 fields")
                add(field())
            }
            when {
                consume('\r') -> consume('\n')
                offset < text.length && !consume('\n') -> invalid()
                else -> Unit
            }
        }

    private fun field(): String {
        if (consume('"')) return quoted()
        val start = offset
        while (offset < text.length && text[offset] !in ",\r\n") {
            if (text[offset] == '"') invalid()
            offset++
        }
        return text.substring(start, offset)
    }

    private fun quoted(): String =
        buildString {
            while (offset < text.length) {
                val char = text[offset++]
                if (char == '"') {
                    if (!consume('"')) return@buildString
                }
                append(char)
            }
            invalid()
        }

    private fun consume(char: Char): Boolean {
        if (text.getOrNull(offset) != char) return false
        offset++
        return true
    }

    private fun invalid(): Nothing = throw InvalidCsv(row, "Malformed CSV quoting")
}
