package music.discovery.provider

import kotlin.jvm.JvmInline

private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")

/** ISRC identifies a sound recording, not a release or playlist track. */
@JvmInline
internal value class RecordingCode private constructor(
    val value: String,
) {
    companion object {
        fun parse(text: String): RecordingCode? {
            val compact = text.trim().replace("-", "").uppercase()
            return compact.takeIf(isrcPattern::matches)?.let(::RecordingCode)
        }
    }
}

internal data class RecordingCodes(
    val mbid: RecordingMbid,
    val codes: List<RecordingCode>,
)

internal fun interface RecordingCodeLookup {
    suspend fun recordingCodes(mbid: RecordingMbid): PublicRead<RecordingCodes>
}

internal fun recordingMbidOrNull(text: String): RecordingMbid? =
    try {
        RecordingMbid(text.trim().lowercase())
    } catch (_: IllegalArgumentException) {
        null
    }
