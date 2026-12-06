# Music Discovery

Music Discovery is an experimental online playlist generator, not a streaming player.
The CSV workflow uses public catalog data without an account or API key.
Last.fm and Spotify are optional Desktop integrations. The app does not collect Grammy
nominations automatically; use an authorized archive.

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

## Generate from an authorized nomination archive

Open Recipes and import a local archive that you have permission to use. Select an edition,
categories and grouping, then approve the Last.fm lookup separately. Only after the app
verifies online evidence can it produce a reviewed ZIP. An incomplete result needs separate
confirmation before exporting. The app does not certify the archive as the complete official
Grammy list.

Last.fm metadata requires Pro on the API key owner. Under Integrations you can add that key or connect Spotify with your own public
Spotify app client ID. On macOS you can keep access in Keychain. Otherwise, use the explicit
session-only option. Room keeps only references to remembered secrets, not the secrets themselves.

## Transfer Spotify data to Last.fm

Open **Integrations → Transfer Spotify to Last.fm** in Desktop. Select extracted JSON
from the [Spotify data export](https://support.spotify.com/al/article/understanding-your-data/):
`YourLibrary.json` for liked songs and/or Extended Streaming History JSON for recent plays.
The transfer does not need a Spotify API key. Connect Last.fm for writing using your API key
and shared secret, then approve in the browser. Last.fm requires Pro on the key owner's
account for likes and duplicate checks. You can remember the connection in macOS Keychain.

Check the destination account and the preview, then explicitly approve the write. Old and
private plays are excluded; for recent plays, the original date is used and the start is
estimated from the played duration. A delayed export can leave no eligible plays. If a write
could not be confirmed, check Last.fm directly; the app does not blindly retry. No live
account transfer has been verified.

## Review an optional Spotify export

From reviewed award results, prepare a group for Spotify. In Integrations, find each exact
recording and keep the verified version. You can also look up a reviewed recording UUID or
enter an ISRC separately. No Spotify lookup or playlist change happens simply by staging a group.

Use your existing private Spotify playlist or separately request an empty unlisted playlist.
Unlisted is not an access restriction: set the playlist to private in Spotify before appending.
Load the verified group or paste confirmed Spotify track URIs. Preview the exact playlist and
separately approve the append. The app preserves existing tracks and stops rather than
repeating an uncertain write. See [provider gates](docs/PROVIDERS.md) for account requirements
and what has not been tested live.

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
