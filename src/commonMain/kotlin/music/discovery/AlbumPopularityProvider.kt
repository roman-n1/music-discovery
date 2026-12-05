package music.discovery

internal fun interface AlbumPopularityProvider {
    suspend fun observe(album: Entry.Album): AlbumObservations
}

internal sealed interface AlbumObservations {
    data class Available(
        val observations: List<Observation>,
    ) : AlbumObservations

    data class Unavailable(
        val reason: AlbumUnavailable,
    ) : AlbumObservations
}

internal enum class AlbumUnavailable(
    val description: String,
) {
    UNVERIFIED_IDENTITY("The nominated release or its track identities are not verified"),
    DIFFERENT_TRACKLIST("The provider tracklist does not match the nominated release"),
    MISSING_EVIDENCE("At least one nominated track has no comparable popularity evidence"),
    CREDENTIAL_REJECTED("The popularity provider did not accept the local credential"),
    RATE_LIMITED("The popularity provider temporarily limited requests"),
    PROVIDER_UNAVAILABLE("The popularity provider could not verify release evidence"),
}
