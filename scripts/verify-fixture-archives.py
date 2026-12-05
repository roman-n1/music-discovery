#!/usr/bin/env python3
"""Validate externally observable ZIP contents from the two synthetic CLI commands."""

import csv
import hashlib
import io
import json
from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile


EXPECTED_TITLES = ["Track 2", "Track 5", "Track 3", "Track 1"]
REPORT_FILES = {"manifest.json", "report.json", "report.md"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_checksums(archive, manifest, names):
    hashes = manifest["sha256"]
    require(set(hashes) == names - {"manifest.json"}, "checksum coverage differs from archive contents")
    for name, expected in hashes.items():
        actual = hashlib.sha256(archive.read(name)).hexdigest()
        require(actual == expected, f"checksum mismatch: {name}")


def verify_playlist(archive, name):
    with io.StringIO(archive.read(name).decode("utf-8"), newline="") as data:
        reader = csv.DictReader(data, strict=True)
        require(reader.fieldnames == ["title", "artist", "album"], "unexpected CSV header")
        rows = list(reader)
    require(all(set(row) == {"title", "artist", "album"} for row in rows), "unexpected CSV columns")
    require(all(row["artist"] and row["album"] for row in rows), "incomplete track metadata")
    require([row["title"] for row in rows] == EXPECTED_TITLES, "unexpected track order or selection")


def verify(path):
    with ZipFile(path) as archive:
        entries = archive.namelist()
        names = set(entries)
        playlist_files = names - REPORT_FILES
        require(len(entries) == len(names), "duplicate archive members")
        require(REPORT_FILES <= names and len(playlist_files) == 1, "reports or single playlist missing")
        playlist = next(iter(playlist_files))
        require(re.fullmatch(r"playlists/001-[\w-]+\.csv", playlist), "unexpected playlist path")
        manifest = json.loads(archive.read("manifest.json"))
        expected = {"schema": 1, "status": "complete", "playlists": 1, "playlistEntries": 4,
                    "uniqueRecordings": 4, "nominations": 2, "unresolved": 0}
        require(all(manifest.get(key) == value for key, value in expected.items()), "unexpected manifest totals")
        verify_checksums(archive, manifest, names)
        verify_playlist(archive, playlist)


def main(paths):
    if len(paths) != 2:
        raise SystemExit("Expected the fixture CLI and local archive CLI ZIP paths")
    for name in paths:
        try:
            verify(Path(name))
        except (BadZipFile, OSError, ValueError, KeyError, TypeError, csv.Error) as error:
            raise SystemExit(f"{name}: {error}") from error
        print(f"{name}: ZIP manifest, checksums and playlist verified")


if __name__ == "__main__":
    main(sys.argv[1:])
