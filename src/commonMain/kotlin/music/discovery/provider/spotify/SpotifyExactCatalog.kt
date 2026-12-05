package music.discovery.provider.spotify

import io.ktor.client.engine.HttpClientEngine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import music.discovery.credential.CredentialMaterial
import kotlin.jvm.JvmInline

internal const val SPOTIFY_SEARCH_LIMIT = 10
internal const val SPOTIFY_SEARCH_MAX_OFFSET = 1_000

private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")
private val spotifyIdPattern = Regex("[A-Za-z0-9]{22}")

/** A recording identifier, not a release or popularity metric. */
@JvmInline
internal value class ExactIsrc private constructor(
    val value: String,
) {
    companion object {
        fun parse(text: String): ExactIsrc? {
            val compact = text.trim().replace("-", "").uppercase()
            return compact.takeIf(isrcPattern::matches)?.let(::ExactIsrc)
        }
    }
}

internal enum class AccountAvailability { Available, Unavailable, Unknown }

internal data class SpotifyCatalogCandidate(
    val uri: SpotifyTrackUri,
    val title: String,
    val artists: List<String>,
    val album: String,
    val availability: AccountAvailability,
) {
    /** Canonical link from the validated catalog ID, not an arbitrary returned URL. */
    val providerLink: String get() = "https://open.spotify.com/track/${uri.value.substringAfterLast(':')}"
}

internal sealed interface SpotifyCatalogLookup {
    data class Review(
        val candidates: List<SpotifyCatalogCandidate>,
        val hasMore: Boolean,
    ) : SpotifyCatalogLookup

    data class Failed(
        val reason: SpotifyProblem,
    ) : SpotifyCatalogLookup
}

internal sealed interface SpotifyCatalogSelection {
    data class Confirmed(
        val candidate: SpotifyCatalogCandidate,
    ) : SpotifyCatalogSelection

    data object IdentityChanged : SpotifyCatalogSelection

    data object MarketNotVerified : SpotifyCatalogSelection

    data class Failed(
        val reason: SpotifyProblem,
    ) : SpotifyCatalogSelection
}

/** One bounded read request per user-selected search page. Nothing here writes or selects a track. */
internal class SpotifyExactCatalog(
    engine: HttpClientEngine,
    token: CredentialMaterial,
) : AutoCloseable {
    private val wire = SpotifyWireClient(engine, token)

    suspend fun lookup(
        isrc: ExactIsrc,
        offset: Int = 0,
    ): SpotifyCatalogLookup =
        when (val reply = wire.searchExact(isrc, offset)) {
            is SpotifyReply.Body -> reply.value.catalogPage(isrc, offset)
            is SpotifyReply.Denied -> SpotifyCatalogLookup.Failed(reply.reason)
            SpotifyReply.Failed -> SpotifyCatalogLookup.Failed(SpotifyProblem.Unavailable)
        }

    /** Called only after the person picks a displayed candidate. Never substitute another release. */
    suspend fun confirm(
        isrc: ExactIsrc,
        expected: SpotifyTrackUri,
    ): SpotifyCatalogSelection =
        when (val reply = wire.track(expected)) {
            is SpotifyReply.Body -> reply.value.confirmTrack(isrc, expected)
            is SpotifyReply.Denied -> SpotifyCatalogSelection.Failed(reply.reason)
            SpotifyReply.Failed -> SpotifyCatalogSelection.Failed(SpotifyProblem.Unavailable)
        }

    override fun close() = wire.close()
}

@Serializable
private data class SearchWire(
    val tracks: TracksWire,
)

@Serializable
private data class TracksWire(
    val offset: Int,
    val total: Int,
    val next: String? = null,
    val items: List<CatalogTrackWire>,
)

@Serializable
private data class TrackIdWire(
    val isrc: String? = null,
)

@Serializable
private data class NamedWire(
    val name: String,
)

@Serializable
private data class CatalogTrackWire(
    val id: String,
    val uri: String,
    val type: String,
    val name: String,
    val artists: List<NamedWire>,
    val album: NamedWire,
    @SerialName("external_ids") val external: TrackIdWire? = null,
    @SerialName("is_playable") val playable: Boolean? = null,
    @SerialName("is_local") val local: Boolean = false,
    val restrictions: Map<String, String>? = null,
)

private fun String.catalogPage(
    isrc: ExactIsrc,
    offset: Int,
): SpotifyCatalogLookup {
    val page = decodeSpotify<SearchWire>()?.tracks ?: return SpotifyCatalogLookup.Failed(SpotifyProblem.InvalidResponse)
    val size = page.items.size
    val valid = page.offset == offset && page.total >= 0 && size <= SPOTIFY_SEARCH_LIMIT
    val hasMore = !page.next.isNullOrBlank()
    return if (!valid || (hasMore && size == 0)) {
        SpotifyCatalogLookup.Failed(SpotifyProblem.InvalidResponse)
    } else {
        val choices = page.items.mapNotNull { it.candidate(isrc) }.distinctBy(SpotifyCatalogCandidate::uri)
        SpotifyCatalogLookup.Review(choices, hasMore)
    }
}

private fun String.confirmTrack(
    isrc: ExactIsrc,
    expected: SpotifyTrackUri,
): SpotifyCatalogSelection {
    val decoded =
        decodeSpotify<CatalogTrackWire>() ?: return SpotifyCatalogSelection.Failed(SpotifyProblem.InvalidResponse)
    val selected = decoded.candidate(isrc)
    return when {
        selected == null || selected.uri != expected -> SpotifyCatalogSelection.IdentityChanged
        selected.availability != AccountAvailability.Available -> SpotifyCatalogSelection.MarketNotVerified
        else -> SpotifyCatalogSelection.Confirmed(selected)
    }
}

private fun CatalogTrackWire.candidate(isrc: ExactIsrc): SpotifyCatalogCandidate? {
    if (!matches(isrc) || !displayable()) return null
    val availability =
        when {
            playable == false || !restrictions.isNullOrEmpty() -> AccountAvailability.Unavailable
            playable == true -> AccountAvailability.Available
            else -> AccountAvailability.Unknown
        }
    return SpotifyCatalogCandidate(SpotifyTrackUri(uri), name, artists.map(NamedWire::name), album.name, availability)
}

private fun CatalogTrackWire.matches(isrc: ExactIsrc): Boolean {
    val actual = external?.isrc?.let(ExactIsrc::parse)
    val onlineRecording = type == "track" && !local && actual == isrc
    return onlineRecording && spotifyIdPattern.matches(id) && uri == "spotify:track:$id"
}

private fun CatalogTrackWire.displayable(): Boolean {
    val hasArtistCredit = artists.isNotEmpty() && artists.none { it.name.isBlank() }
    return name.isNotBlank() && hasArtistCredit && album.name.isNotBlank()
}
