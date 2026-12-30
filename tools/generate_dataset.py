#!/usr/bin/env python3
"""Build a text-free, deterministic verse word-count corpus from local JSON."""

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
from pathlib import Path
from typing import Any


BOOK_IDS = (
    "genesis", "exodus", "leviticus", "numbers", "deuteronomy", "joshua", "judges",
    "ruth", "1_samuel", "2_samuel", "1_kings", "2_kings", "1_chronicles",
    "2_chronicles", "ezra", "nehemiah", "esther", "job", "psalms", "proverbs",
    "ecclesiastes", "song_of_solomon", "isaiah", "jeremiah", "lamentations",
    "ezekiel", "daniel", "hosea", "joel", "amos", "obadiah", "jonah", "micah",
    "nahum", "habakkuk", "zephaniah", "haggai", "zechariah", "malachi", "matthew",
    "mark", "luke", "john", "acts", "romans", "1_corinthians", "2_corinthians",
    "galatians", "ephesians", "philippians", "colossians", "1_thessalonians",
    "2_thessalonians", "1_timothy", "2_timothy", "titus", "philemon", "hebrews",
    "james", "1_peter", "2_peter", "1_john", "2_john", "3_john", "jude", "revelation",
)


class InputError(ValueError):
    """An input problem safe to report without exposing source text."""


def read_json(path: Path) -> Any:
    try:
        with path.open("r", encoding="utf-8") as stream:
            return json.load(stream)
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        raise InputError(f"could not read valid JSON from {path}") from exc


def positive_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value > 0


def validate_manifest(manifest: Any) -> list[dict[str, Any]]:
    if not isinstance(manifest, dict) or set(manifest) - {"books", "fixture_notice"} or "books" not in manifest:
        raise InputError("manifest must contain a books array and optional fixture_notice")
    if "fixture_notice" in manifest and not isinstance(manifest["fixture_notice"], str):
        raise InputError("manifest fixture_notice must be a string")
    books = manifest["books"]
    if not isinstance(books, list) or len(books) != 66:
        raise InputError("manifest must describe exactly 66 books")
    for order, (book, expected_id) in enumerate(zip(books, BOOK_IDS, strict=True), 1):
        if not isinstance(book, dict) or set(book) != {"book_id", "chapters"}:
            raise InputError(f"invalid manifest entry at book order {order}")
        if book["book_id"] != expected_id:
            raise InputError(f"manifest book order mismatch at position {order}")
        chapters = book["chapters"]
        if not isinstance(chapters, list) or not chapters:
            raise InputError(f"book {expected_id} has no chapter limits")
        for chapter_num, verse_count in enumerate(chapters, 1):
            if not positive_int(verse_count):
                raise InputError(f"invalid verse limit at {expected_id} chapter {chapter_num}")
    return books


def build_dataset(source: Any, manifest: Any) -> dict[str, Any]:
    limits = validate_manifest(manifest)
    if not isinstance(source, dict) or set(source) - {"verses", "fixture_notice"} or "verses" not in source:
        raise InputError("source must contain a verses array and optional fixture_notice")
    if "fixture_notice" in source and not isinstance(source["fixture_notice"], str):
        raise InputError("source fixture_notice must be a string")
    rows = source["verses"]
    if not isinstance(rows, list) or not rows:
        raise InputError("source verses must be a non-empty array")

    expected = {
        (book["book_id"], chapter, verse)
        for book in limits
        for chapter, verse_count in enumerate(book["chapters"], 1)
        for verse in range(1, verse_count + 1)
    }
    counts: dict[tuple[str, int, int], int] = {}
    for row in rows:
        if not isinstance(row, dict) or set(row) != {"book_id", "chapter", "verse", "text"}:
            raise InputError("each source row must contain book_id, chapter, verse, and text")
        key = (row["book_id"], row["chapter"], row["verse"])
        if not isinstance(key[0], str) or not positive_int(key[1]) or not positive_int(key[2]):
            raise InputError("source reference fields must be valid positive identifiers")
        if key not in expected:
            raise InputError("source contains a reference outside the manifest limits")
        if key in counts:
            raise InputError("source contains a duplicate verse reference")
        text = row["text"]
        if not isinstance(text, str) or not text.strip():
            raise InputError("source verse text must be a non-empty string")
        counts[key] = len(text.split())
        if counts[key] <= 0:
            raise InputError("source verse has no whitespace-delimited words")
    if counts.keys() != expected:
        raise InputError("source coverage does not match manifest")

    books_out = []
    for order, book in enumerate(limits, 1):
        chapters = []
        for chapter, verse_count in enumerate(book["chapters"], 1):
            chapters.append({
                "chapter": chapter,
                "verses": [
                    {"verse": verse, "word_count": counts[(book["book_id"], chapter, verse)]}
                    for verse in range(1, verse_count + 1)
                ],
            })
        books_out.append({"book_id": book["book_id"], "canonical_order": order, "chapters": chapters})
    return {"schema_version": 1, "books": books_out}


def write_atomic(path: Path, payload: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp_path: str | None = None
    try:
        with tempfile.NamedTemporaryFile(dir=path.parent, prefix=f".{path.name}.", delete=False) as stream:
            temp_path = stream.name
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(temp_path, 0o644)
        os.replace(temp_path, path)
    finally:
        if temp_path and os.path.exists(temp_path):
            os.unlink(temp_path)


def validate_distinct_paths(input_path: Path, manifest_path: Path, output_path: Path) -> None:
    try:
        output_resolved = output_path.resolve()
        protected_paths = (input_path.resolve(), manifest_path.resolve())
    except (OSError, RuntimeError) as exc:
        raise InputError("could not resolve input, manifest, and output paths") from exc
    if output_resolved in protected_paths:
        raise InputError("output path must be distinct from input and manifest paths")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path, help="local structured source JSON")
    parser.add_argument("--manifest", required=True, type=Path, help="local canonical bounds manifest JSON")
    parser.add_argument("--output", required=True, type=Path, help="destination corpus JSON")
    args = parser.parse_args(argv)
    try:
        validate_distinct_paths(args.input, args.manifest, args.output)
        dataset = build_dataset(read_json(args.input), read_json(args.manifest))
        payload = (json.dumps(dataset, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")
        write_atomic(args.output, payload)
    except (InputError, OSError, TypeError) as exc:
        print(f"corpus generation failed: {exc}", file=sys.stderr)
        return 1
    print(f"wrote corpus metadata to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
