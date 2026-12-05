# Music Discovery

Music Discovery is an online app. The first-run workflow will use public catalog data
without requiring an account or API key. Existing synthetic demos and fixture tools are
for development and verification, not an offline product mode. See [the decision](docs/adr/0004-capability-levels.md).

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

## Generate from local archives

Run the checked-in synthetic demo or pass your own authorized local inputs:

```sh
./gradlew generateArchive
./gradlew generateArchive -Parchive=nominations.json -Precipe=recipe.json \
  -Pobservations=observations.json -ParchiveOutput=playlists.zip
```

The files in [examples/demo](examples/demo) show the recipe, nomination manifest and recorded
observations. The command makes no network requests and does not authenticate these files as
official data. Incomplete nomination manifests are rejected. Missing ranking evidence and stale
category IDs produce a partial result; opt in to saving it with `-PallowPartial=true`.

## Desktop offline preview

```sh
./gradlew run
```

Generate a preview from the bundled synthetic archive, then use **Save ZIP** to export it.
The app displays the path it saved. Live providers aren't connected in this increment.
`./gradlew createDistributable` builds a local Desktop distribution; Linux is the CI host.

### Online CSV review without API keys

With JDK 21, provide a UTF-8 CSV headed `title,artist` (optionally `album`) and a new output path:

```sh
./gradlew --console=plain discoverCsv -PcsvInput=tracks.csv -PdiscoveryOutput=review.zip
```

This CLI increment handles up to 25 accepted records per run. It shows invalid and possible
duplicate records before asking to send the accepted search fields to MusicBrainz. Choose a
recording version for each track or skip it. Only confirmed recording IDs are sent to ListenBrainz.
Its counts describe ListenBrainz, not Spotify or overall popularity; unavailable counts are not
zero. The app asks again before writing. Choose `.csv` for playlist rows, `.json` for the review
with evidence and omissions, or `.zip` for both and a checksum manifest. Use text import mode
when opening untrusted CSV in spreadsheet software.

This path needs internet, not a provider account or an API key. The separate synthetic fixture
commands only exercise development and CI. Desktop is not wired to this online path yet.
