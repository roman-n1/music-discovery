# 0004: Online discovery without requiring credentials

Status: accepted product direction, 2026-12-05. This supersedes the earlier offline-first proposal.
This document is a decision, not evidence that a live integration works.

Music Discovery is an online application. Internet access is required for its discovery workflow.
The minimum tier requires neither an account nor an API key; there is no standalone offline mode.
This does not imply a server or account for the app itself. Desktop and CLI remain the initial clients.

| Capability | What it unlocks | Gate |
| --- | --- | --- |
| Open catalog | Choose a CSV with title and artist, optionally album; inspect record errors, look up recording candidates in [MusicBrainz](https://musicbrainz.org/doc/MusicBrainz_API) and confirm identities. Fetch public counts from [ListenBrainz](https://listenbrainz.readthedocs.io/en/latest/users/api/popularity.html) for confirmed recording MBIDs. Review and explicitly export CSV, JSON or ZIP. | Internet access plus request limits, terms, and contract verification. No account or key. |
| Additional popularity source | Last.fm adds a separate source of evidence. Its counts must not be summed with ListenBrainz counts or described as Spotify streams. | API key, permitted use and actual verification. |
| Playlist destination | Spotify adds direct export of confirmed matches. It does not require Last.fm. | OAuth PKCE, an authorized app/account and current Spotify limits. Follow ADR 0003 for recovery. |

- Parse and validate the CSV on the client. On the user's lookup action, send only the search fields
  needed for MusicBrainz, not the whole file. Send only confirmed recording MBIDs to ListenBrainz.
- Do not auto-select by search rank, silently merge duplicate-looking rows, or substitute zero for
  missing observations. Mark unresolved, declined and unavailable results distinctly. Record source,
  observation time and coverage. ListenBrainz counts represent its own audience.
- Keep in-progress input and review state when the network fails; show which stage failed and allow
  retry. Do not fall back to a fake result, an offline user mode, or synthetic provider data.
- Use a meaningful app User-Agent, honor service limits, and keep optional integrations independent.
  The app must not fetch official Grammy data automatically without verified permission.
- Keep synthetic fixtures and mocked provider flows for reproducible development and CI. They are
  not an offline product mode and never count as verification of live integrations.

First acceptance path: `CSV → explicit MusicBrainz lookup → confirm recording identities →
ListenBrainz evidence → review → export` through Desktop and CLI. Test without credentials in
CI, including malformed input, ambiguous candidates, observed zero vs missing counts, provider
failure/retry, and end-to-end export. Live behavior has a separate verification gate.
