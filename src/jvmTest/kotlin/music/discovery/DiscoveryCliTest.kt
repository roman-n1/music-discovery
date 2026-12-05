package music.discovery

import kotlinx.coroutines.test.runTest
import music.discovery.provider.CatalogQuery
import music.discovery.provider.ListenCounts
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.PublicRead
import music.discovery.provider.RecordingCandidate
import music.discovery.provider.RecordingMbid
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryCliTest {
    @Test
    fun requiresConsentBeforeNetworkAndDoesNotExport() =
        runTest {
            val fixture = CliFixture()
            val result = runDiscoveryCli(input, fixture, terminal("no"), { "now" }) { error("Unexpected export") }
            assertEquals(DiscoveryOutcome.Cancelled, result)
            assertTrue(fixture.queries.isEmpty())
            assertTrue(fixture.requested.isEmpty())
        }

    @Test
    fun manualChoiceRetryAndExplicitExportUseOnlyConfirmedIds() =
        runTest {
            val fixture = CliFixture(listOf(PublicRead.Unavailable, PublicRead.Available(mapOf(second to zero))))
            val log = ByteArrayOutputStream()
            val dir = Files.createTempDirectory("discovery-cli")
            val zip = dir.resolve("review.zip")
            try {
                val terminal = terminal("yes\n2\nskip\nyes\nyes\n", log)
                val result =
                    runDiscoveryCli(input, fixture, terminal, { "now" }) { report ->
                        exportDiscovery(report, zip, DiscoveryFormat.Zip)
                    }
                assertEquals(DiscoveryOutcome.Saved, result)
                assertEquals(listOf(listOf(second), listOf(second)), fixture.requested)
                assertTrue(log.toString(Charsets.UTF_8).contains("0 listens, 0 listeners"))
                ZipFile(zip.toFile()).use { archive ->
                    val report =
                        recipeJson.decodeFromString<DiscoveryReport>(
                            archive.getInputStream(archive.getEntry("report.json")).bufferedReader().readText(),
                        )
                    assertEquals(
                        second,
                        report.tracks
                            .single()
                            .confirmed.recording.id,
                    )
                    assertEquals(OmittedReason.Skipped, report.omitted.single().reason)
                    assertEquals(4, report.rejected.single().row)
                    assertEquals(zero, report.tracks.single().evidence)
                    assertEquals("now", report.tracks.single().observedAt)
                }
            } finally {
                Files.deleteIfExists(zip)
                Files.deleteIfExists(dir)
            }
        }

    @Test
    fun supportsStandaloneCsvAndJsonWithoutOverwritingExistingFiles() =
        runTest {
            val dir = Files.createTempDirectory("discovery-formats")
            val csv = dir.resolve("output.csv")
            val json = dir.resolve("output.json")
            try {
                val user = terminal("yes\n1\nskip\nyes\n")
                val result =
                    runDiscoveryCli(input, CliFixture(), user, { "now" }) { report ->
                        exportDiscovery(report, csv, DiscoveryFormat.from(csv))
                        exportDiscovery(report, json, DiscoveryFormat.from(json))
                        assertFailsWith<IllegalArgumentException> { exportDiscovery(report, csv, DiscoveryFormat.Csv) }
                    }
                assertEquals(DiscoveryOutcome.Saved, result)
                val playlist = readDiscoveryCsv(csv)
                assertEquals(listOf("Song"), playlist.tracks.map { it.title })
                val report = recipeJson.decodeFromString<DiscoveryReport>(Files.readString(json))
                assertEquals(listOf(first), report.tracks.map { it.confirmed.recording.id })
            } finally {
                Files.deleteIfExists(csv)
                Files.deleteIfExists(json)
                Files.deleteIfExists(dir)
            }
        }

    @Test
    fun decliningOutputAfterReviewDoesNotWrite() =
        runTest {
            val fixture = CliFixture()
            var saved = false
            val result = runDiscoveryCli(input, fixture, terminal("yes\n1\nskip\nno\n"), { "now" }) { saved = true }
            assertEquals(DiscoveryOutcome.Cancelled, result)
            assertFalse(saved)
            assertEquals(listOf(listOf(first)), fixture.requested)
        }

    @Test
    fun noExportWhenCountsRemainUnavailable() =
        runTest {
            val fixture = CliFixture(listOf(PublicRead.Unavailable))
            val result =
                runDiscoveryCli(input, fixture, terminal("yes\n1\nskip\nno\n"), { "now" }) {
                    error("No export on failure")
                }
            assertEquals(DiscoveryOutcome.Failed, result)
        }
}

private val first = RecordingMbid("11111111-1111-4111-8111-111111111111")
private val second = RecordingMbid("22222222-2222-4222-8222-222222222222")
private val zero = ListenCounts.Observed(0, 0)
private val input = parseLocalCsv("title,artist,album\nSong,Artist,Album\nSkipped,Artist,Album\n,Artist,Album")

private fun terminal(
    commands: String,
    log: ByteArrayOutputStream = ByteArrayOutputStream(),
): DiscoveryTerminal = DiscoveryTerminal(commands.reader().buffered(), PrintStream(log, true, Charsets.UTF_8))

private val defaultReplies = listOf(PublicRead.Available(mapOf(first to zero)))

private class CliFixture(
    private val replies: List<PublicRead<Map<RecordingMbid, ListenCounts>>> = defaultReplies,
) : OpenDiscovery {
    val queries = mutableListOf<CatalogQuery>()
    val requested = mutableListOf<List<RecordingMbid>>()

    override suspend fun candidates(query: CatalogQuery): PublicRead<List<RecordingCandidate>> {
        queries += query
        return PublicRead.Available(
            listOf(
                RecordingCandidate(first, "Song", "Artist", "live", emptyList()),
                RecordingCandidate(second, "Song", "Artist", "studio", emptyList()),
            ),
        )
    }

    override suspend fun listenCounts(confirmed: List<RecordingMbid>): PublicRead<Map<RecordingMbid, ListenCounts>> {
        requested += confirmed
        return replies[requested.lastIndex]
    }

    override fun close() = Unit
}
