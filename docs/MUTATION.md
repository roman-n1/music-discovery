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
