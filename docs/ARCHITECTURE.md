# Architecture and engineering rules

Decision 0001 · 2026-12-05 · Accepted for the JVM fixture vertical slice.

## Dependency and lifetime boundaries

Common Kotlin owns recipe, validated identities, complete-cohort ranking and playlist formation.
Repository/adapter boundaries translate absent or malformed external data into explicit outcomes.
The JVM host owns files and ZIP; neither ranking nor grouping performs I/O. No platform expansion
is assumed until each target compiles and runs its own smoke tests.

For M3, Actron's documented retained screen store owns only screen transitions. Decompose owns
navigation and component lifetimes. A separate application worker and Room KMP persistence will
own durable generation and exports. Screens observe durable work; leaving a screen is not a
cancellation request. Cross-component communication uses typed bridges, not callbacks or an event bus.

## Compose and types

Adopt [Actron's presentation rule](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/skills/compose-presentation/SKILL.md):
Compose only renders prepared immutable data and forwards intents. Availability, filtering, sorting
and formatting belong outside composables. Use explicit tri-state category selection and typed run
phases instead of phase flags. Independent recipe preferences remain Boolean, but do not add new
Boolean fields to public UiModels or Boolean logic inside Composables. Set up a syntax-aware
guard with no inherited exceptions when the first screen is added. A syntax guard complements,
rather than replaces, review of business logic placement.

Use [Actron's absence policy](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/doc/guides/absence-policy.md)
at project boundaries: no nullable domain/presentation contracts, sentinel strings, or hidden states.
Formatters and platform bridges may translate nullable third-party values locally.

## Verification

For new behavior, prove a distinguishing failure before fixing it and assert through the production
entry point. Coroutine tests use controlled scheduling and observable synchronization, not sleeps.
Run the checked-in wrapper, style checks, Detekt and tests. Start the mutation feasibility spike
with ranking, exclusion, deduplication and splitting compiled for JVM. Evaluate PIT against the
actual Kotlin and test setup, and report real survivors separately from nonviable generated mutants.
Never report a score from a normal test run or introduce a gate that quietly excludes eligible code.

No account secrets in fixtures, journals, export files, binaries or PR workflows. Real keys and live
verification are deferred until the end, per owner direction. Mocked checks do not prove live access.

## High cohesion, low coupling

Apply [Actron's responsibility guide](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/skills/high-cohesion-low-coupling/SKILL.md)
and [dependency boundary guide](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/skills/clean-architecture/SKILL.md)
before choosing an API, owner, or lifecycle. The project's concrete rules are:

- **Information Expert:** ranking owns comparable cohorts, scores and tie-breaking. A provider owns
  precise interpretation of its observations; it does not select tracks. The immutable plan owns
  the selected recordings and evidence. Derive counts from it instead of maintaining parallel totals.
- **Controller / Creator:** the application composition root wires real implementations through
  constructors. A screen machine coordinates its own legal actions, not provider authentication,
  the lifetime of a worker, or the storage schema.
- **Protected Variations / Dependency Inversion:** core defines only ports with current callers.
  Provider DTOs, Room entities, credentials and platform file APIs do not escape their adapters.
  A ZIP exporter consumes a plan and never ranks tracks or changes a recipe.
- **Single Responsibility / Interface Segregation:** split by a different reason to change and by
  the contract the caller needs, not by line count. No generic manager, callback registry, or
  speculative use-case layer. A new module needs a real ownership or build boundary.
- **Behavioral compatibility:** swapping an adapter must preserve typed outcomes, cancellation,
  ordering, and lifecycle. Retrying a provider read and retrying an uncertain remote mutation
  are different operations. Persist and reconcile the latter; do not hide it behind a generic retry.
- **Controlled nondeterminism:** time, seed and external inputs that change output are explicit.
  Assert on the generated plan and actual ZIP surface, not on private helper placement.

For a PR that changes a boundary, state who owns the data and side effects, what cancellation
means, and which test would catch a duplicate owner or silently skipped input. See
[Actron's testing strategy](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/skills/testing-strategy/SKILL.md)
and [static-analysis rules](https://github.com/roman-n1/actron/blob/v1.0.0-beta.3/skills/static-analysis/SKILL.md).
Do not introduce suppressions, baselines or lower thresholds to pass CI.
