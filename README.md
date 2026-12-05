# Music Discovery

Music Discovery is an experimental online playlist generator, not a streaming player.
Its first workflow uses public catalog data without an account or API key. It does not
fetch Grammy data or connect to Last.fm or Spotify yet.

## Review a CSV online

With JDK 21, start the Desktop app:

```sh
./gradlew run
```

Open a UTF-8 CSV headed `title,artist` (optionally `album`). Review the imported rows, approve
the MusicBrainz lookup, then choose an exact recording version for each row or skip it.
Approve the ListenBrainz request separately: only the IDs of recordings you selected are sent.
The counts describe ListenBrainz, not Spotify or overall popularity. Missing evidence is not zero.
A failed request keeps the current input and selections for retry. If you want to pause, replace the
saved draft before closing the app. You can reopen or delete it on this device. Resuming never
sends a request until you approve it again.

Review the results and export to a new `.csv`, `.json` or `.zip` file.
CSV contains playlist rows, JSON contains evidence and omissions, and ZIP includes both plus
a checksum manifest. Use text import mode when opening untrusted CSV in spreadsheet software.
`./gradlew createDistributable` builds a Desktop distribution; Linux is the CI host.

The CLI offers the same workflow for up to 25 accepted records per run, like Desktop:

```sh
./gradlew --console=plain discoverCsv -PcsvInput=tracks.csv -PdiscoveryOutput=review.zip
```

## Development: verify the synthetic fixture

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

## Development: verify archive imports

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
