package music.discovery.provider

import music.discovery.AlbumCredit
import music.discovery.AlbumObservations
import music.discovery.AlbumPopularityProvider
import music.discovery.AlbumUnavailable
import music.discovery.Entry
import music.discovery.Observation
import music.discovery.ObservationSource

internal class LastFmAlbumPopularity(
    private val evidence: LastFmEvidenceRepository,
) : AlbumPopularityProvider {
    override suspend fun observe(album: Entry.Album): AlbumObservations {
        val release = album.release.value.lowercase()
        val credit = album.credit
        if (credit !is AlbumCredit.Declared || !album.hasVerifiedIds(release)) {
            return AlbumObservations.Unavailable(AlbumUnavailable.UNVERIFIED_IDENTITY)
        }
        val request = LastFmAlbumRequest(release, credit.title, credit.artist, album.tracklist.size)
        return when (val listing = evidence.album(request)) {
            is LastFmAlbumRead.Available -> verify(album, listing)
            LastFmAlbumRead.IncompleteTracklist -> AlbumObservations.Unavailable(AlbumUnavailable.DIFFERENT_TRACKLIST)
            is LastFmFailure -> AlbumObservations.Unavailable(listing.albumProblem())
        }
    }

    private suspend fun verify(
        album: Entry.Album,
        listing: LastFmAlbumRead.Available,
    ): AlbumObservations =
        if (matchesTracklist(album, listing)) {
            collect(album, ObservationSource.ProviderLink(listing.catalogUrl))
        } else {
            AlbumObservations.Unavailable(AlbumUnavailable.DIFFERENT_TRACKLIST)
        }

    private suspend fun collect(
        album: Entry.Album,
        source: ObservationSource,
    ): AlbumObservations {
        val rows = mutableListOf<Observation>()
        for (track in album.tracklist) {
            val result = evidence.observation(track)
            if (result !is LastFmRead.Observed) return AlbumObservations.Unavailable(result.trackProblem())
            rows += result.observation.copy(source = source)
        }
        return AlbumObservations.Available(rows)
    }
}

private fun Entry.Album.hasVerifiedIds(release: String): Boolean =
    this.release.namespace == "musicbrainz" && validLastFmMbid(release) && tracklist.isNotEmpty() &&
        tracklist.all { it.id.namespace == "musicbrainz" && validLastFmMbid(it.id.value.lowercase()) }

private fun matchesTracklist(
    album: Entry.Album,
    listing: LastFmAlbumRead.Available,
): Boolean =
    album.tracklist.size == listing.tracks.size &&
        album.tracklist.zip(listing.tracks).all { (wanted, actual) ->
            wanted.title.sameIdentityText(actual.title) && wanted.artist.sameIdentityText(actual.artist)
        }

private fun LastFmFailure.albumProblem(): AlbumUnavailable =
    when (this) {
        LastFmRead.IdentityMismatch -> AlbumUnavailable.DIFFERENT_TRACKLIST
        LastFmRead.AuthenticationRequired -> AlbumUnavailable.CREDENTIAL_REJECTED
        is LastFmRead.RateLimited -> AlbumUnavailable.RATE_LIMITED
        LastFmRead.NotFound, LastFmRead.Unavailable, LastFmRead.InvalidResponse -> AlbumUnavailable.PROVIDER_UNAVAILABLE
    }

private fun LastFmRead.trackProblem(): AlbumUnavailable =
    when (this) {
        LastFmRead.MissingPlaycount -> AlbumUnavailable.MISSING_EVIDENCE
        is LastFmFailure -> albumProblem()
        is LastFmRead.Observed -> AlbumUnavailable.PROVIDER_UNAVAILABLE
    }
