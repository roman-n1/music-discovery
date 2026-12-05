# 0004: A useful app before connecting a provider

Status: proposed product direction. This is not an implementation or a live-provider test.

| User-facing mode | What it unlocks | Gate |
| --- | --- | --- |
| Local files | Import a local UTF-8 CSV (`title,artist,album`; album optional), preview rows and row errors, review duplicates and export CSV/JSON/ZIP. No account, network or upload. Keep unknown versions rather than silently merging them. | Verify import through CLI and Desktop using the same plan and reports. |
| Open catalog | Optional online enrichment: resolve tracks/releases and identifiers through [MusicBrainz](https://musicbrainz.org/doc/MusicBrainz_API), then fetch public per-recording counts from [ListenBrainz](https://listenbrainz.readthedocs.io/en/latest/users/api/popularity.html) for confirmed recording MBIDs. Show source, date and coverage. These are ListenBrainz counts, not Spotify streams or universal popularity. | Separate opt-in to send only fields needed for lookup; respect service use terms, rate limits and meaningful User-Agent; validate contracts/permissions. Missing counts are not zero; unmatched and ambiguous entries remain visible. |
| Additional popularity source | Last.fm adds a separate popularity signal, not a replacement for offline features or a prerequisite for Spotify. Keep any comparison explicit and normalize comparable cohorts rather than summing raw counts. | API key plus terms and actual verification. |
| Destination connection | Spotify authorization adds preview and direct export of confirmed matches where permitted. It works with a local playlist without requiring Last.fm. | OAuth PKCE and an authorized app/account; Development Mode constraints apply. Follow ADR 0003 for recovery. |

Model these as independent typed capabilities, not four cascading unlock gates, UI booleans or payment tiers. Ask for a new connection at the action that uses it. Keep local workflows usable offline and when provider requests fail. No Grammy crawling or claim of official coverage follows from this direction.

First milestone: one real user workflow `local CSV → validation and review → export` through the CLI and Desktop, without any provider client being invoked. Verify Unicode, quoted separators and newlines, malformed rows, input counts and non-destructive duplicate review. Next add MusicBrainz candidate matching and ListenBrainz counts behind explicit online enrichment with credential-free contract tests. Do not advertise live capability until separately verified.
