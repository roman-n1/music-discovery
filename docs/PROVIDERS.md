# Provider capability ledger

Initial review: 2026-12-05. Only deterministic synthetic fixtures may be called functional before adapter and source checks pass.

| Provider | Official sources | Gate |
| --- | --- | --- |
| Recording Academy | [Grammy Awards](https://www.grammy.com/awards/) | Verify exact 2027 source, permission/terms, category taxonomy and completeness signal before enabling live fetch. |
| Last.fm | [album.getInfo](https://www.last.fm/api/show/album.getInfo), [track.getInfo](https://www.last.fm/api/show/track.getInfo), [API terms](https://www.last.fm/api/tos) | Contract, API key, safe caching and terms review pending; never assume global counts when only user counts exist. |
| Spotify | [2026 Dev Mode migration](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide), [add items](https://developer.spotify.com/documentation/web-api/reference/add-items-to-playlist), [developer policy](https://developer.spotify.com/policy) | Current add-items endpoint has request batch size 100 in reference; actual account access, scopes, playlist capacity and terms for ranking remain gates. No real writes without approval. |
| Deezer / Apple Music / YouTube | Not assessed | Planned, not supported. |
