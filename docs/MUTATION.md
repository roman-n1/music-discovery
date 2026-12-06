# JVM mutation-testing feasibility

PIT 1.30.2 ran on compiled Kotlin/JVM classes at the offline archive checkpoint (`6f9e98f`).
The scope was deliberately limited to `RankingKt*`, `GenerationKt*`, `Generator*`, and
`Taxonomy*` and the `GenerationTest*` suite. This is a feasibility baseline, not a score
for the entire project, changed source set, or MVP.

| PIT status | Count |
| --- | ---: |
| Killed by tests | 87 |
| Timed out | 4 |
| Survived | 18 |
| No coverage | 19 |
| Total | 128 |

PIT reported 71% (91/128, including timeouts), which does **not** meet the target. Some
survivors are ordinary business logic, including weighting and top-N boundaries. Others
appear in generated coroutine or inline comparator code and have not been classified.
There is no approval to exclude survivors, lower the target, or enable a passing CI gate.

To reproduce this baseline, run `jvmTest`, then launch
[`org.pitest.mutationtest.commandline.MutationCoverageReport`](https://pitest.org/quickstart/commandline/)
on JDK 21 with the JVM compile outputs, test runtime classpath and PIT 1.30.2 runtime classpath.
Use these selections and the default mutators:

```text
--targetClasses music.discovery.RankingKt*,music.discovery.GenerationKt*,music.discovery.Generator*,music.discovery.Taxonomy*
--targetTests music.discovery.GenerationTest*
--sourceDirs src/commonMain/kotlin
--reportDir build/reports/pit
--outputFormats XML,HTML
--threads 2
```

Next, distinguish baseline survivors with weighted tie-score and boundary cases, evaluate
PIT's Kotlin support on real bytecode, and automate only a pinned, reproducible measurement.
Keep remaining correctness gaps visible even before the mutation gate is integrated.

The follow-up with weighted average tie-score, top-N and singleton tests ran the same selection:
93 killed by tests, 4 timed out, 13 survived, 18 not covered (128 total). PIT reported 76%
including timeouts, up from 71%. Outstanding mutants still require coverage or classification.

## Spotify archive transfer to Last.fm

The JDK 21 and PIT 1.30.2 probe uses the same class and test selection with and
without the Kotlin filters in `io.github.dan323:pitest-kotlin-plugin:0.4.0`.
The plugin SHA-256 is `8dae79e337fd19d42b0386f1590b8b4f116b1a527478d4f8d6c86cf17bb2200e`.
The selection covers the archive policy, destination history and write orchestration:

```text
--targetClasses music.discovery.provider.lastfmimport.TransferPlanKt*,music.discovery.provider.lastfmimport.SpotifyArchiveDraft*,music.discovery.provider.lastfmimport.TransferRunner*
--targetTests music.discovery.provider.lastfmimport.TransferPlanTest*,music.discovery.provider.lastfmimport.TransferBoundaryTest*
--sourceDirs src/jvmMain/kotlin
--outputFormats XML,HTML
--threads 2
```

Keep the default PIT mutator selection unset in both runs. On the first green
117-test suite, plain PIT found 106 test kills, 8 timeouts, 14 survivors and
19 uncovered mutations (147 total). The remaining raw results map to Kotlin
null checks and coroutine continuation bytecode, not the transfer rules.
With default Kotlin filters alone, all 97 generated mutants in this selection
were killed by tests, with no timeout, survivor or uncovered mutant. Tests
exercise exact row and duration boundaries, duplicate pagination, account and
track fingerprints, and ambiguous write recovery. This is not a whole-project
score and does not enable a CI threshold or require the plugin in the build.
