# Acceptance trace

This trace describes verified slices, not an MVP completion claim.

| Criterion | Evidence in this slice | Still open |
| --- | --- | --- |
| AC-01 | Taxonomy tests: hierarchy, invalid cycle, stale IDs; fixture JSON recipe. | Editor tri-state UI, real editions, later Room migration. |
| AC-02 | Synthetic reconciliation/exclusion and explicit archive manifest mismatch tests. | Official Grammy snapshot, genre evidence across fields and completeness checks. |
| AC-03 | Top-three test yields 2, 5, 3; separately nominated 1 remains; overlap retains both evidence records. | Catalog-backed identity verification. |
| AC-04 | Tests distinguish incomplete from observed zero; deterministic consensus, union and fallback; Last.fm mock preserves an observed zero. | User-approved partial selection and live evidence/edition validation. |
| AC-05 | Split conservation and 100/100/50; Unicode and ZIP manifest checksums. | Soundiiz import compatibility and all export UI/workflows. |
| AC-06 | Not implemented. | Mock Spotify recovery before any live writes. |
| AC-07 | Statechart JVM compatibility transition, dedup/split properties, exclusion precedence. | Replay, persisted recovery, and mutation score remain open. |
| AC-08 | CLI validates a versioned synthetic nomination archive and ranking observations, runs the engine, and produces a ZIP; partial output requires explicit opt-in. | Grammy → Last.fm → ZIP + mock Spotify; final authorized live checks. |
| AC-09 | CLI and Desktop use the same online CSV parsing, catalog, evidence and report contracts. | Complete recipe editor, persistent jobs, and non-Linux platform validation. |

The first user-facing CSV path is online without credentials. Its acceptance gate is explicit
catalog lookup, confirmation before fetching counts, reporting of unmatched and unavailable rows,
and reviewed export. Synthetic fixtures validate code and packaging but do not satisfy the
live verification gate or constitute an offline product mode.

The online CLI now exercises real user decisions through its terminal entry point with fake
providers: decline before lookup, select a recording version, retry unavailable counts without
losing that selection, and approve writing a new CSV/JSON/ZIP. Failed evidence cannot
be turned into a fabricated score or a successful export. This is not a live or Desktop test.


The Desktop component test enters through the default Decompose route and dispatches the actions
rendered by the same view as Compose, with fake providers and an actual ZIP output. It checks
consent before either service, return from Integrations without losing the draft, no-candidate
omission, one selected version, unavailable counts then retry, an observed zero and explicit
save. A separate machine test covers throttled retry, activation cancellation and stale results.
These are not tests of live service access or durable process recovery.


Desktop can explicitly pause a review in a single local Room draft, then continue after recreating
the app root without replaying network consent. Room close/reopen verifies recipe and draft storage;
deleting a draft does not delete a recipe. The full recipe editor, migration tests for later schema
versions, and durable provider jobs remain open.

The credential-storage boundary uses Room for references only. JVM tests reopen a real Room file
with a fake vault, distinguish a locked/missing/unavailable vault, verify local disconnect without
remote revocation, and inspect the file for the synthetic secret marker. The v1→v2 migration opens
a database created from the checked-in v1 schema and retains existing recipes. Actual system-vault
integration and live credential validity are separate gates.

Last.fm HTTP contract tests exercise the exact release MBID, canonical track count, ordered track
positions, attribution and rejection of a different or incomplete edition. Separate tests check
concurrent track lookup with one request, expiry, observed zero and Retry-After blocking both
album and track calls. These mocked checks do not verify an account, external access or real editions.

Desktop Last.fm connection tests execute the retained machine and real Room metadata against a
fake key vault and probe. Saving and reopening send no requests; only Test exercises the probe;
session-only never writes to the vault; local disconnect clears the persisted reference.
Native macOS storage is tested separately against a temporary isolated Keychain, not real keys.

AC-06 partial evidence: the pure append safety tests serialize checkpoints across an uncertain
write and verify a 347-item simulation concludes with exact multiplicity and order. An unchanged
prefix after timeout, a wrong account, partial pages and an inconsistent snapshot never yield
another POST instruction. No transport or live account is exercised by this test.

AC-06 further partial evidence: Room-backed worker tests exercise a restart after an ambiguous
write, persisted compare-and-set, and concurrent local workers. All provider operations remain
fake; no transport retries, playlist creation, OAuth scopes or live account writes are claimed.

Spotify public-client authorization is exercised with a local loopback callback and a mocked
token endpoint. That verifies state, S256, private scope checking and form shape, not real
registration, live redirect, token refresh or account permissions.

The Spotify mocked HTTP transport and Room worker are also tested together: four POSTs with
347 items, recovery after a successful but unacknowledged second POST, exact account/version
checks, and final playlist equality. Throttling, quota and auth are distinct at the mocked
transport boundary; no live account or retry scheduler is implied.

Desktop award recipe coverage: category inclusion updates real tri-state selections, editing and
saving use the retained machine, and Room restores the active recipe. Importing a second synthetic
edition surfaces its stale exclusion and prevents overwrite until explicitly removed. This is not
proof of a live Grammy fetch or Last.fm generation.

Room-backed retry checks distinguish a definitive POST rejection from a rejected read during
an uncertain operation, honor a stored Retry-After across reopen, and preserve the one-refresh
budget. The token refresh form is verified with mocks; live refresh and user approval remain untested.

The award-generation engine also runs with the verified Last.fm album-evidence adapter in a
mocked case. An incorrect track order is stopped before any count call; a matching title with
another recording ID is not accepted, and positive evidence carries the source attribution.

The Desktop recipe flow enters online consent before starting Last.fm, separates partial ZIP
approval, and uses a new-file export. A worker test drops one screen waiter and attaches another
without duplicating network work; a Room journal test restores approved inputs without queries
until explicit resume. No live provider credentials were used.

Desktop Spotify connection tests use synthetic grants and a fake vault with real Room. Reopening
does not call the provider, an explicit test uses one refresh if expired, and session-only
does not survive a service restart. Local disconnect is distinct from remote revocation.

The Desktop Spotify append route verifies separately entered track URIs and an existing private
playlist without writing anything during preview. The screen test dispatches approval before
preview (nothing happens), then approves the exact reviewed proposal. A Room-backed test preserves
existing duplicate tracks and refuses a second job with the same account and playlist. Actual
Spotify authorization, provider-side writes, automatic matching and creation remain unverified.

The optional exact Spotify catalog screen accepts a reviewed ISRC and lists exact matches only.
The user chooses the version; the second read must agree on the ISRC and URI and report account
playability. The verified URI is available for separate append preview, without writing a
playlist from the lookup. Mocked results include duplicate editions, substituted URI and
unknown market evidence. No real account, credential or Spotify playlist was accessed.

Creation is tested against synthetic Ktor responses and an actual temporary Room database with
a reconnect between checks. A lost success reply does not lead to another POST; confirmed
empty playlist IDs survive reopening. The Desktop test verifies neither review nor inspection
creates a playlist before the separate approval. The provider visibility flag is not considered
proof of access privacy. Actual Spotify creation was not performed.

A mocked MusicBrainz lookup checks the reviewed recording UUID and request fields, rejects a
different response UUID and invalid codes, and preserves distinct exact codes. The Desktop
screen test proves that lookup does not contact Spotify until the user deliberately chooses one
code found for that recording; an injected choice from another recording is ignored.

A reviewed Desktop award group may be staged locally for Spotify matching. The screen tests
confirm that staging sends no provider request, reading MusicBrainz does not query Spotify, and
the verified URI is not kept until an explicit action. A draft test proves exact player URI
order even when tracks are verified out of order, and refuses a stale result after replacement.
Loading the verified subset only fills the append form; it never submits a playlist write.

A mocked authorization refusal pauses a saved Spotify append across a Room reopen. The
Desktop screen requires a new explicit refresh action for the same reviewed target, and the
successful refresh clears only the authorization pause while spending the single saved
recovery allowance. The existing read-back rules still govern all append safety decisions.

Spotify → Last.fm: deterministic tests cover archive parsing and old/private row
exclusion, exact duplicate review, Pro refusal, a missing write acknowledgment,
and closing and reopening the Room journal. This is not live account evidence.
