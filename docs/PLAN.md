# Implementation plan

Baseline requirements: [original specification](../SPECIFICATION.md). The later [online-only decision](adr/0004-capability-levels.md)
supersedes its offline product assumptions. Do not conflate fixture support with provider support.

| Stage | Status | Deliverable and exit check |
| --- | --- | --- |
| M0 | Verified locally and in CI | Pinned JDK/Gradle and Actron, architecture and provider gates documented. |
| M1 | Verified on fixtures | Common ranking, recipe and identity contracts; synthetic CLI to auditable ZIP; no-key online path. |
| M2 | Source and live access gates | Authorized archive import, exact Last.fm edition and track identity, caching/rate limits under mocked coverage. |
| M3 | Verified on Desktop and in CI | Compose/Actron/Decompose, localized review and export, Room migrations and isolated macOS Keychain test. |
| M4 | Live account gate | Spotify PKCE, reviewed catalog match and explicit create/append/recovery verified on fixtures; no live write. |
| M5 | Out of MVP | Android/iOS compile and smoke, Web storage decision, additional providers. |

## Initial decisions

Read [architecture and engineering rules](ARCHITECTURE.md) before choosing a boundary or lifecycle.

- Shared domain in KMP commonMain; JVM-only filesystem and CLI in jvmMain. No placeholder Gradle modules. Introduce explicit dependency boundaries with real adapters; domain does not import transport, UI, or database APIs.
- Actron beta.3 at 72709642cbd4221c4099a6b03e3d2d0d9a3a9e3d. Match its Kotlin 2.4.21, Compose 1.12.2 and Decompose 3.5.0; dependency resolution and an actual host compile remain the gates, not the documentation matrix.
- Screen owner retains `screenMachine` stores through `ComponentContext.retainedMachine`; Compose collects snapshots via `collectAsUiState`; durable workers use independently persisted checkpoints. Credential storage never enters recipes or snapshots.
- No private reference implementation was supplied or accessed. Fixtures are synthetic and never described as official nominees.

## Initial baseline and evidence

- See [acceptance trace](ACCEPTANCE.md). Verified with Gradle 9.8.2 + JDK 21: `ktlintCheck detekt jvmTest fixtureCli`; 8 tests passed, including the published Actron JVM transition; fixture produced 1 playlist with 4 entries.
- Read both supplied source files in full. Inspected Actron beta.3 source, README, integration guide, absence policy, platform matrix, Decompose integration, and agent skills.
- Public Maven Central served the pinned StateChart POM. No account-dependent data verified. See [providers](PROVIDERS.md).
- See the later evidence below and [mutation feasibility](MUTATION.md). Live providers and mobile/Web targets are not established by hosted JVM/desktop checks.

### M2 checkpoint

- Versioned local archive import and manifest reconciliation are usable via the JVM CLI. A manifest mismatch prevents use, and a complete import retains unresolved entries. Source permission for automated Grammy fetching remains unverified.
- Ktor MockEngine covers the Last.fm read contract without keys. The later opt-in Desktop adapter uses explicit consent and strict identity checks. A live account verification remains separate.


### Development fixture archive generation

- One JVM entry point consumes the same versioned recipe, nomination snapshot and popularity evidence files that later hosts can use. ZIP output stays behind explicit user action; incomplete manifests cannot be exported and incomplete plans need a separate opt-in.
- End-to-end CI runs `generateArchive` against the synthetic demo. The supplied evidence is not a live Last.fm response and the fixture does not certify the official Grammy nomination set.
- Keep moving without credentials: next establish the Desktop compile/launch path with the same offline workflow, define Room-owned recipe/job persistence, and exercise Spotify recovery behind mocked ports. Do not replace the missing provider permission, identity evidence or real account verification with synthetic success.

Verification (JDK 21, checked-in Gradle wrapper, strict dependency verification):
`./gradlew --no-daemon ktlintCheck detekt jvmTest fixtureCli validateSnapshot generateArchive -Psnapshot=examples/synthetic-snapshot.json`
passed. JVM: 17 tests, zero failures/errors/skips. The archive demo generated one playlist with
four entries: ranked tracks 2, 5 and 3 plus the separately nominated track 1.

### M3 Desktop packaging baseline

The first Desktop build validated the Actron/Decompose integration and packaging using a synthetic
test harness. That harness now runs only in tests. The production route is the online CSV workflow
below; no synthetic input is bundled in the packaged app.

### Online first run without credentials

The first production path is CSV input → open catalog → identity review → public popularity evidence
→ export. Internet is required; API keys and account connections are not. The imported file is parsed
on the client and never uploaded wholesale. Existing fixture and snapshot commands remain development
tools, not a supported offline mode. Last.fm and Spotify are independent optional capabilities.

Optional integration credentials must survive restart on the same device.
See [ADR 0005](adr/0005-credential-storage.md): OS credential storage for secrets, Room for
non-secret connection metadata. The base online path neither requires nor creates credentials.

The first online increment implements the shared CSV parser, explicit recording selection and
HTTP contracts for MusicBrainz and ListenBrainz. No live check or mutation score is claimed for this increment.

### CI lanes

Pull requests and main pushes run five named jobs: wrapper integrity; Kotlin formatting and Detekt;
JVM tests (including architecture and mocked provider contracts); CLI fixtures and ZIP contract; and
a Linux Desktop distribution and window-start smoke test. Gradle jobs start only after the wrapper
passes, then run independently with strict dependency verification. The CLI job opens both generated
archives, checks declared payload hashes and verifies the expected playlist order and counts.
Test reports and successful archive files are retained as workflow artifacts. This CI uses no service
credentials; it does not claim live-service or additional-platform coverage. Mutation testing remains
a tracked gap in [the PIT baseline](MUTATION.md), not a lowered or advisory success threshold.

### Online CLI entry point

`discoverCsv` is an interactive, internet-dependent CLI entry point with one 25-record batch.
The local CSV is parsed before any HTTP request. The user authorizes field lookup, chooses each
recording version (or skips), reviews evidence, then explicitly approves file output. A temporary
service outage can be retried in the same session without losing previous choices; throttle or
invalid responses stop without writing archives. No provider accounts are required.

### Online Desktop entry point

The default route is the online CSV flow. A Decompose-retained Actron store owns draft input,
catalog consent, per-row identity review, counts consent and export review. A modal file adapter
keeps parsing and saving outside Compose. The two providers use the same network contracts as CLI.
Each external request belongs to an activation; cancellation keeps the current review position,
and out-of-date results cannot advance a newer activation. A throttle blocks Retry until its
minimum delay; failed lookups retain previous choices. The same reviewed report and writers are
used by both hosts. The new-file policy publishes a complete file without replacing an existing
target. If the destination filesystem cannot publish it atomically without replacement, it reports
a save failure and keeps the review.

Room recipes/job checkpoints, real native credential storage, and independently authorized live
provider verification remain open. In-memory review is not claimed to survive process death.

Linux/JDK 21 verification: `./gradlew --no-daemon --dependency-verification=strict
ktlintCheck detekt jvmTest createDistributable` passed with 39 JVM tests. The shipped JAR contains
no synthetic fixture or offline preview. Hosted CI separately checks the packaged Java HTTP module and window launch.

### Save and resume Desktop review

Room KMP 2.8.5 with the bundled SQLite driver holds versioned recipes and one explicitly saved
Desktop draft per device. The app only writes a draft when the user chooses the replace-and-pause
action. The draft contains accepted parsed rows, skipped rows and confirmed recording choices, not
the original CSV, file path, evidence queries, network consent, or credentials. Reopening a draft
requires a new approval before any query; no background network operation is scheduled. Delete
removes the stored draft; it does not affect previously exported files. The repository can also
store and reload versioned recipes; the full recipe editor and migration to a later schema remain
separate work. A future durable external job must have its own checkpoint and recovery policy,
not be represented by this draft.

The JVM backend uses a platform-specific app data directory and a generated Room schema checked
into `schemas/`. It initializes storage on first draft action, not on startup or during the basic
online flow. No system credentials or external accounts are required. See the official
[AndroidX Room release notes](https://developer.android.com/jetpack/androidx/releases/room) and
[SQLite KMP drivers](https://developer.android.com/kotlin/multiplatform/sqlite).

Verified locally on Linux/JDK 21 with strict dependency verification: `ktlintCheck detekt jvmTest
createDistributable` (42 JVM tests, zero failures/errors/skips). One test closes and reopens the
same SQLite database; a separate Desktop test saves from the production route and restores with
a new Decompose root without issuing a provider request. CI also compares generated Room schema
files with the checked-in baseline.

### Optional connection storage boundary

Room schema v2 adds provider-to-reference metadata only. It migrates v1 without resetting recipes
or review drafts. The vault port owns the secret; if a vault write was interrupted, a reference
alone cannot mark a provider connected. A locked vault retains the reference for retry. Local
disconnect removes the vault item and its reference, but does not claim remote revocation.

The repository and migration are exercised with an actual local SQLite file and a fake OS vault.
The native Keychain adapter, provider validation and the corresponding UI are not enabled here.
Do not expose the integration as usable until its actual host storage and lifecycle are verified.

### macOS Keychain adapter

The JVM host uses macOS Security and CoreFoundation APIs directly. No real secret is put on a
command line or saved by the app to a file. Operations are confined to this app's service and
opaque slot, against one local file-based Keychain. Use of the standard local keychain avoids
requiring code-signing entitlements for this development build. Read/update/delete suppress
authentication UI and map locked, missing and unavailable states separately.

`keychainSmoke` exercises native storage through an isolated temporary macOS Keychain on CI with
synthetic bytes: missing, add, read from a newly opened adapter, replace, delete, missing. The
passphrase is generated for the temporary runner Keychain and is not a provider secret. Production
connection UI and consent to a session-only fallback remain separate.

### Last.fm album evidence adapter

The mock-tested adapter reads an album via its exact MusicBrainz release ID and reconciles its
reported title, artist, track positions and track count with the nominated edition. A wrong ID,
missing rank or truncated result cannot become a successful album lookup. It keeps the Last.fm
catalog URL for attribution and never invents a recording ID from a title. Last.fm's audience
counts are not Spotify streams or cross-provider ranking evidence.

The application-facing repository serializes reads within one credential session. It spaces requests
at least one second apart, honors numeric Retry-After across album and track reads, and applies a
one-minute hold when the provider signals rate limiting without a numeric delay. Operations are
never automatically resubmitted. Only successful track observations are cached for five minutes
in a bounded in-memory cache, never persisted. No actual credentials or calls were used for this
increment, and the credentialed application workflow is not yet exposed.

### Last.fm connection screen

Desktop connects Last.fm independently of the no-key search. The masked local prompt transfers
the key directly into an owned memory buffer, not an Actron action, UI state, journal or Room.
Choose explicitly between macOS Keychain and use until exit. Returning to the screen restores
local status only. The Test button alone submits the key with the documented public Last.fm
example; it sends no imported playlist text and stores no proof of live validity across restart.
Removing the key is local only; a locked Keychain does not masquerade as a successful removal.

The connection does not switch on an album generation workflow. That still requires verified
recipe/job boundaries and an authorized account smoke. Ordinary CI supplies only synthetic keys
and fake provider outcomes, including restart and explicit session-only behavior.

### Spotify append-only recovery model

[ADR 0003](adr/0003-spotify-recovery.md) bounds each write to 100 URIs and each recovery page to
50. Pure decisions require the authorized account and playlist, complete pagination, stable
snapshot before and after reading, and exact ordered contents including existing duplicates.
They tell the caller to persist an in-doubt batch before posting. If read-back shows only the
previous prefix, the decision waits; lack of observed commit cannot authorize a second POST.

JVM simulations round-trip the checkpoint and prove 347 items plan as 100/100/100/47 even when
the second acknowledgement is lost. Partial pages, version changes, account changes and
unrelated edits do not authorize writes. Still open: transactional Room worker, real/sandboxed
transport, bounded safe retry and refresh, creation recovery, PKCE and live permission gates.

### Durable Spotify append checkpoints

A v3 Room migration adds one append job per account and playlist. Each transition compares
the stored revision and preserves the approved baseline and additions. The worker takes an OS
file lock plus an in-process guard across read, durable in-doubt reservation and one POST. If
locking is unavailable it refuses to post. It cannot create/delete a playlist and neither
acknowledgement nor cancellation permits replay; a later stable read is required. The lock
serializes this app's workers, not external Spotify clients editing the same playlist.

JVM tests close and reopen Room with a fake remote, reject stale revisions, exclude another
worker while a post is outstanding, and confirm a late commit without sending it twice.
Spotify transport/authentication and actual provider permissions remain separate.

### Spotify public-client authorization boundary

The JVM creates independent random verifier and state values, uses S256, and binds a short-lived
HTTP listener on an ephemeral port at the explicit loopback IP. The callback requires the exact
route, correct state and a single delivery. It never displays or logs the code. Token exchange
submits the verifier to the fixed Spotify accounts host, without a client secret or redirects,
and checks the private playlist scopes before returning short-lived credential material.

Unit tests cover the RFC challenge vector, duplicate/unknown state, one-shot callback over
loopback and the real request shape against mocked token responses. Browser launch, stored
Spotify connection, token refresh and real access remain separate. No accounts were used.

### Spotify append contract through Room and mock HTTP

The append transport uses the immutable `account_id` from `/me`, not the mutable display ID.
It checks playlist snapshots around complete fixed-host pagination, rejects local, relinked,
missing or non-track rows, and never follows a redirect or a returned pagination URL. The HTTP
adapter distinguishes quota, throttling, authentication, permission and ambiguous write outcomes.
A Room-and-MockEngine integration test runs 347 tracks through four POSTs after losing a successful
second reply and reopening the database. No real token, remote playlist or write was used.
The UI, durable handling of known rejections, refresh and live access remain open.

### Desktop award recipe editor

An explicitly chosen, authorized nominations JSON archive is parsed on the device and reconciled
against its own declared manifest. This is not an authenticity or completeness certification
against the Recording Academy site. No source is fetched or bundled. The editor shows the actual
category tree and selection count, with three states for parent selection; excluded ancestors
cannot be overridden silently. The title, top N, grouping and cap are saved to Room only on Save.
The active recipe survives restart; importing another edition preserves its IDs and blocks
saving until the user explicitly resolves stale IDs. The archive itself is not persisted.

This slice edits settings only, not an offline generation route. Live Last.fm-backed generation,
complete provider controls, and real Grammy-source authorization remain separate.

### Durable Spotify retry gates

Explicit provider rejections and ambiguous writes differ. A definitive write rejection records a
durable pause without leaving a false uncertain write; a failed read never clears an existing
uncertain POST. Numeric Retry-After becomes an absolute deadline and makes early worker steps
no-ops, including after a database reopen. A quota/permission stop has no assumed retry date.
A successful token refresh can be recorded once, and a subsequent authentication rejection
requires reauthorization. The PKCE token client is tested with a mock refresh response, including
the case where the provider does not issue a replacement refresh token. No retries are scheduled
or issued automatically without a worker step and no actual account is involved.

### Last.fm evidence for award generation

The online album evidence adapter requires source-supplied album credit, a MusicBrainz release ID
and track recording IDs. It verifies the returned edition and the complete ordered title/artist
tracklist before requesting counts. Individual lookups use recording IDs and check the returned
ID as well as title/artist. Wrong IDs, partial evidence, throttling and missing keys produce
reviewable unresolved decisions rather than a fabricated ranking. Successful observations carry
the provider catalog link. Existing synthetic fixture generation keeps its explicit fixture path.

A mocked cohort exercises the generation engine with five nominated album tracks and a separate
nomination. The published order is 2, 5, 3, then separately nominated 1. No real Last.fm request,
official nominee match or provider-data persistence has been verified.

### Desktop online award generation and preview

From an authorized local nomination archive and reviewed recipe, the user separately approves
an online Last.fm lookup. The app-owned worker survives leaving the recipe screen and can be
cancelled. Room v4 records the user-supplied input and recipe only: no credentials or provider
counts are stored. A saved input can be used after restart only after a new approval; it is
not a persisted online result. The UI shows actual playlist/evidence and unresolved decisions.
A partial result requires its own explicit save action; a run without verified online
observations cannot save a ZIP. A new-name export cannot overwrite an existing file.

These tests use approved synthetic archive fixtures and mocked Last.fm data. Actual source
authorization, a real provider account, cross-provider options and live data use remain separate.

### Spotify connection on Desktop

The optional connection screen uses a user-supplied public app client ID and opens the system
browser only after explicit authorization. It stores the resulting grant in the macOS Keychain
or uses it until exit if explicitly chosen. Room contains only the reference; restoring the
screen does not contact Spotify. Test verifies the profile and can refresh an expired access
token once. Disconnect removes the local record only. A successful connection test does not
prove playlist-write access and does not create or modify a playlist.

The connection action is tested with fake authorization/profile/refresh and real Room metadata.
PKCE loopback, token exchange and native Keychain are separate mocked or isolated tests.
Actual Spotify developer app configuration and account permissions remain user-side gates.

### Approve a private Spotify append

A reviewed ordered list of Spotify track URIs can be projected against a complete private
playlist read. Invalid input rows block the preview. Duplicate proposal rows and already-present
tracks are counted separately; the approved additions preserve order and never remove existing
items. Public or unknown playlist visibility is rejected in the private-only transport. Before
the explicit approved action no append job exists. Once approved, resume uses the same durable
checkpoint and exact verified read-back rather than creating a duplicate job.

A separate Desktop confirmation shows the exact destination and ordered additions; the active
Spotify account is rechecked when approving or resuming. The API's `public` field is a profile
visibility check, not an access-control guarantee. Set playlist privacy in Spotify itself before
using this route. The app requests private read/write scopes only and never changes visibility.
See [Spotify's playlist documentation](https://developer.spotify.com/documentation/web-api/concepts/playlists).
The current flow accepts confirmed track URIs and one durable append record per account and
playlist. Catalog matching, playlist creation and an authorized live test remain separate.

### Exact Spotify catalog lookup

The catalog adapter accepts a reviewed ISRC, not a guessed title or MusicBrainz ID. One bounded
search page uses Spotify's exact ISRC filter and then checks the returned identifier for each
candidate. Review can show multiple editions; the adapter does not silently choose one, including
when there is a single result. Before accepting a selected URI, a separate track read checks the
same URI, same ISRC and affirmative account playability. Unknown market availability is not
verified. Spotify links accompany candidates; raw catalog payloads are not persisted.

Contracts: [Search](https://developer.spotify.com/documentation/web-api/reference/search),
[Get Track](https://developer.spotify.com/documentation/web-api/reference/get-track),
[Development Mode migration](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide).
The signed-in account's market takes priority. The adapter sends no extra market or copied
local catalog fields. Exact ID acquisition and the visible review route are integrated separately.

### Explicit Spotify playlist creation

A user may review the exact name and connected account, then approve one request to create an
empty unlisted playlist. The account is rechecked at approval. Local Room reserves the operation
using the account/name pair before the first request; a failed or missing response never triggers
a second create, including after restart. A successful result is reported only after persisting
the returned Spotify playlist ID. If the response is inconclusive, inspect Spotify directly.
Storing operation names and IDs locally does not store OAuth secrets.

Spotify's [playlist creation](https://developer.spotify.com/documentation/web-api/reference/create-playlist)
sets the profile visibility flag, not access control. The user sets true privacy in Spotify
before separately previewing and approving a track append. Live authorization and writes
remain gated by a configured real Spotify app and explicit end-user actions.

The optional Spotify catalog screen can look up source recording codes using a reviewed MusicBrainz
recording ID. Pressing this lookup sends only the selected ID to MusicBrainz (no Spotify call). The
response must have the same ID; multiple ISRC values remain separate choices, and no matches are
fabricated. An explicit choice sends just that code to Spotify. The MusicBrainz adapter shares the
normal application request limiter and follows the [MusicBrainz API](https://musicbrainz.org/doc/MusicBrainz_API).

### Pass a reviewed award group to Spotify

On the Desktop award results screen, the user can stage one generated playlist for matching.
The shared draft holds the ordered recording references in memory and does not call providers.
In Integrations the user looks up MusicBrainz recording codes separately, reviews an exact
Spotify candidate and explicitly keeps the verified URI. A versioned reference rejects a
result if the staged group was replaced. The append screen can load the verified tracks in
their original order or explicitly use only the verified subset, with the number left out.
This only fills the append preview; the target is checked and written in separate actions.

If an approved Spotify append is paused after a definite authorization refusal, the Desktop
can explicitly refresh the grant and recheck the same target account. A successful refresh
spends the saved job's one authorization recovery step before resuming. An expired or refused
grant never clears an uncertain batch; the worker still uses verified read-back.

### Desktop Spotify archive → Last.fm transfer

Keep saved tracks and recent eligible listening history. No old dates are rewritten.
Use separate Last.fm write authorization and optional macOS Keychain storage. Before
sending anything, show the selected target account and a paged plan, and check for
exact duplicates in Last.fm history. Reserve each operation in Room before sending
it and never silently repeat an uncertain call from this app.
