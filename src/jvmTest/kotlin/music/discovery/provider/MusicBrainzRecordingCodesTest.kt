package music.discovery.provider

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val REQUESTED = "11111111-0000-0000-0000-000000000000"
private const val DIFFERENT = "22222222-0000-0000-0000-000000000000"
private val recording = RecordingMbid(REQUESTED)

class MusicBrainzRecordingCodesTest {
    @Test
    fun lookupSendsOnlyTheReviewedRecordingIdAndReturnsAllDistinctValidCodes() =
        runTest {
            val fixture =
                MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("musicbrainz.org", request.url.host)
                    assertEquals("/ws/2/recording/$REQUESTED", request.url.encodedPath)
                    assertEquals(setOf("inc", "fmt"), request.url.parameters.names())
                    assertEquals("isrcs", request.url.parameters["inc"])
                    assertEquals("json", request.url.parameters["fmt"])
                    assertEquals("fixture-app", request.headers[HttpHeaders.UserAgent])
                    respond("""{"id":"$REQUESTED","isrcs":["USABC2600001","GBABC2600002","USABC2600001"]}""")
                }
            val codes = listOfNotNull(RecordingCode.parse("USABC2600001"), RecordingCode.parse("GBABC2600002"))
            fixture.use { engine ->
                MetaBrainzClient(engine, "fixture-app").use { client ->
                    val expected = PublicRead.Available(RecordingCodes(recording, codes))
                    assertEquals(expected, client.recordingCodes(recording))
                }
            }
        }

    @Test
    fun aDifferentRecordingOrInvalidCodeIsNeverPresentedAsEvidence() =
        runTest {
            val invalid =
                listOf(
                    """{"id":"$DIFFERENT","isrcs":["USABC2600001"]}""",
                    """{"id":"$REQUESTED","isrcs":["invalid"]}""",
                )
            for (body in invalid) {
                MockEngine { respond(body, HttpStatusCode.OK) }.use { engine ->
                    MetaBrainzClient(engine, "fixture-app").use { client ->
                        assertEquals(PublicRead.InvalidResponse, client.recordingCodes(recording))
                    }
                }
            }
        }
}
