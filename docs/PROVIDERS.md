# Provider capability ledger

Initial review: 2026-12-05. Product adapters are exercised with deterministic mocks; account access and source rights are separate live gates.

| Provider | Official sources | Gate |
| --- | --- | --- |
| Recording Academy | [Grammy Awards](https://www.grammy.com/awards/) | Verify exact 2027 source, permission/terms, category taxonomy and completeness signal before enabling live fetch. |
| Last.fm | [album.getInfo](https://www.last.fm/api/show/album.getInfo), [track.getInfo](https://www.last.fm/api/show/track.getInfo), [API terms](https://www.last.fm/api/tos) | Optional key and exact matching are implemented and mocked. Live key/terms and attribution remain gates; never assume global counts from user counts. |
| Spotify | [2026 Dev Mode migration](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide), [add items](https://developer.spotify.com/documentation/web-api/reference/add-items-to-playlist), [developer policy](https://developer.spotify.com/policy) | Current add-items endpoint has request batch size 100 in reference; actual account access, scopes, playlist capacity and terms for ranking remain gates. No real writes without approval. |
| Deezer / Apple Music / YouTube | Not assessed | Planned, not supported. |

## Review notes

- The [official 2027 edition](https://www.grammy.com/awards/69th-annual-grammy-awards-2027/) and
  [official nominations article](https://www.grammy.com/news/2027-grammys-full-nominations-full-winners-nominees-list/)
  exist. The [site terms](https://www.grammy.com/legal/) restrict unauthorized automated access.
  No authorization for an automatic fetch or redistribution of a complete fixture has been verified.
  Keep live collection disabled; a user-supplied authorized, provenance-bearing snapshot importer
  is an independent path, not a claim that the live adapter is supported.
- Room documents Desktop JVM, Android and iOS setup. The availability of a web SQLite driver
  does not by itself prove Room and durable storage on Web. See [Room KMP](https://developer.android.com/kotlin/multiplatform/room)
  and [SQLite KMP](https://developer.android.com/kotlin/multiplatform/sqlite).
- Use [Ktor engines](https://ktor.io/docs/client-engines.html) on the adapter side. Verify the
  actual engine/target matrix when each adapter is compiled. Use MockEngine for ordinary tests;
  defer credentials and live checks.

## M2 first slice

- The versioned, local nomination import compares its rows to an independently supplied manifest
  and preserves unresolved entries and provenance. It does not establish that a snapshot contains
  all official nominations, nor fetch, copy or redistribute Grammy data.
- The credential-free Last.fm contract tests use Ktor MockEngine and the project specification's
  track.getInfo contract. The adapter reads global playcount only, preserves observed zero, rejects
  unexpected recording versions, does not follow redirects, and exposes provider and HTTP rate
  limits without forwarding upstream error bodies. Real Last.fm docs for these endpoint/terms pages
  were inaccessible through this workspace (HTTP 406); no live request or credentials were used.
  Album discovery, cache, retry orchestration, and authoritative recording-identity verification
  are still open, so there is no user-facing integration advertised as connected.

### Last.fm documentation follow-up (2026-12-05)

The [localized official album documentation](https://www.last.fm/fr/api/show/album.getInfo)
confirms tracklist lookup by MusicBrainz identifier or artist and album. A matching album
name is not evidence that the returned tracks belong to the nominated edition. Gate automatic
ranking on release identity and tracklist evidence; leave ambiguous versions for review.

The indexed [official API terms](https://www.last.fm/ru/api/tos) add storage, attribution and
public-access constraints (notably §§2.7 and 3). Treat the stated 100 MB reasonable-usage cap as an
upper limit subject to change, not as permission to persist or redistribute a cache.
Before live enablement, verify current applicable terms, attribution and public-access conditions
and set a narrower provider-specific storage policy. Local synthetic inputs and the CI artifact
contain no Last.fm data.

### MusicBrainz and ListenBrainz (no-key online path)

References checked 2026-12-05:
[MusicBrainz API](https://musicbrainz.org/doc/MusicBrainz_API),
[recording search fields](https://musicbrainz.org/doc/MusicBrainz_API/Search/RecordingSearch),
[rate limiting](https://musicbrainz.org/doc/MusicBrainz_API/Rate_Limiting),
[ListenBrainz popularity](https://listenbrainz.readthedocs.io/en/latest/users/api/popularity.html).

- MusicBrainz offers no-key non-commercial API access and requires an identifying User-Agent.
  Its public API documents an average one-request-per-second IP limit and a 503 on throttling.
  The read adapter serializes searches per client, starts them at least one second apart,
  and reports both 503 and 429 rather than retrying in a loop. It keeps recording versions
  as separate candidates; catalog search rank is not a confirmation.
- ListenBrainz receives only recording IDs selected for lookup. Use a conservative application
  batch limit of 25 (not a claim about the provider maximum). A count of zero is an observation;
  two null counts mean missing evidence. Unrequested or duplicate response IDs are a protocol error.
- The online CLI and Desktop use these adapters with a repository contact URL. CI uses HTTP fixtures and does not contact live services.

### Spotify desktop authorization (2026-12-05)

The official [PKCE guide](https://developer.spotify.com/documentation/web-api/tutorials/code-pkce-flow)
and [redirect requirements](https://developer.spotify.com/documentation/web-api/concepts/redirect_uri)
allow an explicitly registered loopback IP without a port for ephemeral callback ports.
Register `http://127.0.0.1/oauth/spotify`, not `localhost`, for this implementation. Only
`playlist-read-private` and `playlist-modify-private` are requested for private append.
No public-playlist write, email access, automatic account setup or live-token proof is implied.

### Spotify append identity and pagination (2026-12-05)

[Get Current User's Profile](https://developer.spotify.com/documentation/web-api/reference/get-current-users-profile)
documents `account_id` as the stable account link. Do not silently substitute the older `id`.
[Playlist items](https://developer.spotify.com/documentation/web-api/reference/get-playlists-items)
uses `items[].item` in the current contract. The recovery path verifies a complete read and
rejects relinked, local or unknown items rather than substituting a different identity.

### Spotify files to Last.fm (2026-12-06)

User-selected JSON from the [Spotify account data export](https://support.spotify.com/al/article/understanding-your-data/)
provides saved songs and listening history; this transfer does not use a Spotify developer key.
The archive itself and unrelated personal fields stay on the device. [Last.fm Desktop auth](https://www.last.fm/es/api/desktopauth)
uses an API key and shared secret for signing; see [track.love](https://www.last.fm/es/api/show/track.love)
and the [scrobble contract](https://www.last.fm/pl/api/scrobbling).
[Pro is required](https://support.last.fm/t/api-update-pro-will-not-be-required-to-use-scrobbling-methods/121188)
for creating keys, loving tracks and checking recent Last.fm history. Sending a scrobble is
exempt for existing keys, but the transfer uses the destination history for duplicate checks.
The app uses a rolling 14-day limit based on the [Last.fm history limit discussion](https://support.last.fm/t/retroactively-scrobble-past-tracks-with-original-date/4588).
A Spotify file has end time and played duration, so the app estimates the start and never
gives old plays new dates. Exact artist/title/timestamp overlap does not detect aliases.
The write journal keeps operation fingerprints, not credentials. No live account was used.
