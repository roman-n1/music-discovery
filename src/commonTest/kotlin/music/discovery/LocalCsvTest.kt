package music.discovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LocalCsvTest {
    @Test
    fun handlesBomReorderedHeaderQuotesAndMultilineRecords() {
        val plan = parseLocalCsv("\uFEFFartist,title,album\r\nБьорк,\"Song, \"\"live\"\"\nversion\",\"Álbum\"\r\n")
        assertEquals(listOf(LocalTrack(2, "Song, \"live\"\nversion", "Бьорк", "Álbum")), plan.tracks)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun keepsPossibleDuplicatesAndReportsRejectedRecordsWithoutShiftingNumbers() {
        val plan = parseLocalCsv("title,artist\nSong,Artist\n song ,ARTIST\n,Artist\nOnly title\nLast,Other")
        assertEquals(listOf(2, 3, 6), plan.tracks.map { it.row })
        assertEquals(listOf(listOf(2, 3)), plan.duplicateCandidates)
        assertEquals(
            listOf(RejectedCsvRow(4, CsvProblem.MissingTitleOrArtist), RejectedCsvRow(5, CsvProblem.WrongColumnCount)),
            plan.rejected,
        )
        assertEquals("", plan.tracks.first().album)
    }

    @Test
    fun neverSilentlyContinuesAfterMalformedQuotes() {
        listOf("a,\"unfinished", "\"a\"tail,b", "a\"bad,b").forEach { bad ->
            assertEquals(2, assertFailsWith<InvalidCsv> { parseLocalCsv("title,artist\n$bad") }.row)
        }
    }

    @Test
    fun rejectsAmbiguousHeadersWithoutDroppingFields() {
        listOf("", "title,title,artist", "title,artist,id", "artist,album").forEach { bad ->
            assertEquals(1, assertFailsWith<InvalidCsv> { parseLocalCsv(bad) }.row)
        }
    }
}
