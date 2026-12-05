# Music Discovery

An experimental Kotlin Multiplatform playlist generator, not a streaming player.
This first slice only uses an explicitly synthetic fixture. It does not fetch Grammy data or connect
to Last.fm or Spotify.

## Try the fixture

With JDK 21:

```sh
./gradlew fixtureCli -Poutput=build/discovery.zip
./gradlew jvmTest ktlintCheck detekt
```

The CLI saves a local versioned JSON recipe and exports a ZIP with playlist CSVs, a checksummed manifest
and evidence reports. The output contains no audio. See [plan](docs/PLAN.md), [specification](SPECIFICATION.md),
[architecture](docs/ARCHITECTURE.md) and [provider verification](docs/PROVIDERS.md).

## Validate an authorized nomination snapshot

```sh
./gradlew validateSnapshot -Psnapshot=examples/synthetic-snapshot.json
```

The manifest declares expected category and nomination IDs independently from the rows.
Incomplete or malformed input is rejected from use instead of looking like an empty edition.
The example is synthetic; no Grammy data is bundled or downloaded.
