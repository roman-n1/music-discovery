# Implementation plan

Baseline requirements: [original specification](../SPECIFICATION.md). The later [online-only decision](adr/0004-capability-levels.md)
supersedes its offline product assumptions. Do not conflate fixture support with provider support.

| Stage | Status | Deliverable and exit check |
| --- | --- | --- |
| M0 | In progress | Confirm pinned toolchain and Actron API, document provider decisions, baseline verification and blockers. |
| M1 | In progress | Common ranking, identity, grouping and recipe contracts; synthetic fixture → JVM CLI → auditable ZIP; tests. |
| M2 | In progress | Permission-reviewed Grammy snapshots and versioned parser; Last.fm contract/caching/rate limiting; live verification separately. |
| M3 | In progress | Desktop Compose + Decompose ChildStack + Actron retained screen machines; Room KMP recipes, job checkpoints and migration tests. |
| M4 | Not started | Verified Spotify scopes and endpoints, mock export with reconcile/restart, explicit authorized account smoke. |
| M5 | Out of MVP | Android/iOS compile and smoke, Web storage decision, additional providers. |

## Initial decisions

Read [architecture and engineering rules](ARCHITECTURE.md) before choosing a boundary or lifecycle.

- Shared domain in KMP commonMain; JVM-only filesystem and CLI in jvmMain. No placeholder Gradle modules. Introduce explicit dependency boundaries with real adapters; domain does not import transport, UI, or database APIs.
- Actron beta.3 at 72709642cbd4221c4099a6b03e3d2d0d9a3a9e3d. Match its Kotlin 2.4.21, Compose 1.12.2 and Decompose 3.5.0; dependency resolution and an actual host compile remain the gates, not the documentation matrix.
- Screen owner retains `screenMachine` stores through `ComponentContext.retainedMachine`; Compose collects snapshots via `collectAsUiState`; durable workers use independently persisted checkpoints. Credential storage never enters recipes or snapshots.
- No private reference implementation was supplied or accessed. Fixtures are synthetic and never described as official nominees.

## Evidence and blockers

- See [acceptance trace](ACCEPTANCE.md). Verified with Gradle 9.8.2 + JDK 21: `ktlintCheck detekt jvmTest fixtureCli`; 8 tests passed, including the published Actron JVM transition; fixture produced 1 playlist with 4 entries.
- Read both supplied source files in full. Inspected Actron beta.3 source, README, integration guide, absence policy, platform matrix, Decompose integration, and agent skills.
- Public Maven Central served the pinned StateChart POM. No account-dependent data verified. See [providers](PROVIDERS.md).
- Mutation tooling and scope qualification remain open; no mutation score was measured. Hosted CI, Desktop GUI, later targets and live providers remain unverified.

### M2 checkpoint

- Versioned local archive import and manifest reconciliation are usable via the JVM CLI. A manifest mismatch prevents use, and a complete import retains unresolved entries. Source permission for automated Grammy fetching remains unverified.
- Ktor MockEngine covers the Last.fm read contract without keys. Keep it disconnected from the production UI until the source/identity/cache/retry policy and live verification gates pass.


### Offline archive generation

- One JVM entry point consumes the same versioned recipe, nomination snapshot and popularity evidence files that later hosts can use. ZIP output stays behind explicit user action; incomplete manifests cannot be exported and incomplete plans need a separate opt-in.
- End-to-end CI runs `generateArchive` against the synthetic demo. The supplied evidence is not a live Last.fm response and the fixture does not certify the official Grammy nomination set.
- Keep moving without credentials: next establish the Desktop compile/launch path with the same offline workflow, define Room-owned recipe/job persistence, and exercise Spotify recovery behind mocked ports. Do not replace the missing provider permission, identity evidence or real account verification with synthetic success.

Verification (JDK 21, checked-in Gradle wrapper, strict dependency verification):
`./gradlew --no-daemon ktlintCheck detekt jvmTest fixtureCli validateSnapshot generateArchive -Psnapshot=examples/synthetic-snapshot.json`
passed. JVM: 17 tests, zero failures/errors/skips. The archive demo generated one playlist with
four entries: ranked tracks 2, 5 and 3 plus the separately nominated track 1.

### M3 Desktop preview

- `./gradlew run` opens the offline demo. Desktop previews and exports the same synthetic archive
  as the CLI. Decompose owns the two routes and the Actron store owns preview/save transitions.
- See [Desktop ADR](adr/0002-desktop-offline.md) and [mutation feasibility](MUTATION.md).
- Linux packaging uses `createDistributable`; the Verify workflow launches that packaged binary
  under a virtual X11 display. Local packaging is distinct from that hosted launch check.
- Next: dynamic recipe editing with typed tri-state, persistent recipes and checkpoints in Room,
  real fixture/category input selection, run history, cancellation/retry/recreation coverage, and
  mocked Spotify reconciliation. Live integrations remain disabled.

Local verification on Linux with JDK 21 and strict dependency verification:
`./gradlew --no-daemon ktlintCheck detekt jvmTest fixtureCli validateSnapshot generateArchive createDistributable -Psnapshot=examples/synthetic-snapshot.json`.
The 22 JVM tests passed with zero failures/errors/skips and the Linux distribution built.
The production preview-machine test uses the bundled archive, requires a separate Save action,
and reads the ZIP it creates. Local window startup could not be checked because the sandbox would
not open an X11 socket; the hosted runner is the launch test, not a skipped check.

### Online first run without credentials

The first production path is CSV input → open catalog → identity review → public popularity evidence
→ export. Internet is required; API keys and account connections are not. The imported file is parsed
on the client and never uploaded wholesale. Existing fixture and snapshot commands remain development
tools, not a supported offline mode. Last.fm and Spotify are independent optional capabilities.

Optional integration credentials must survive restart on the same device.
See [ADR 0005](adr/0005-credential-storage.md): OS credential storage for secrets, Room for
non-secret connection metadata. The base online path neither requires nor creates credentials.

The first online increment implements the shared CSV parser, explicit recording selection and
HTTP contracts for MusicBrainz and ListenBrainz. The providers are not yet connected to the
Desktop or CLI entry points. No live check or mutation score is claimed for this increment.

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
invalid responses stop without writing archives. No provider accounts are required. Desktop needs
to wire the same selection/export flow next; this does not claim credential storage or Spotify.
