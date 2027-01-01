#!/usr/bin/env python3
"""Convert the official BLIVRE N4 VPL file into local generator inputs.

The VPL source text stays in a local file outside version control. This script
writes a structured source JSON and a canonical bounds manifest for
`tools/generate_dataset.py`; only derived word-count metadata may be committed.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

from generate_dataset import BOOK_IDS


BLIVRE_BOOK_CODES = (
    "GEN", "EXO", "LEV", "NUM", "DEU", "JOS", "JDG", "RUT", "1SA", "2SA", "1KI",
    "2KI", "1CH", "2CH", "EZR", "NEH", "EST", "JOB", "PSA", "PRO", "ECC", "SOL",
    "ISA", "JER", "LAM", "EZE", "DAN", "HOS", "JOE", "AMO", "OBA", "JON", "MIC",
    "NAH", "HAB", "ZEP", "HAG", "ZEC", "MAL", "MAT", "MAR", "LUK", "JOH", "ACT",
    "ROM", "1CO", "2CO", "GAL", "EPH", "PHI", "COL", "1TH", "2TH", "1TI", "2TI",
    "TIT", "PHM", "HEB", "JAM", "1PE", "2PE", "1JO", "2JO", "3JO", "JUD", "REV",
)
EXPECTED_CHAPTER_COUNT = 1189
EXPECTED_VERSE_COUNT = 31102
_LINE_RE = re.compile(r"^([A-Z0-9]+) (\d+):(\d+) (.+)$")


class InputError(ValueError):
    """A safe input error that never includes biblical source text."""


def parse_vpl(text: str, *, require_official_totals: bool = True) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    current_book_index = -1
    current_chapter: int | None = None
    expected_verse = 1
    chapter_counts: dict[tuple[str, int], int] = {}
    seen_chapters: list[tuple[str, int]] = []

    for line_number, line in enumerate(text.splitlines(), 1):
        if not line:
            raise InputError(f"empty line at line {line_number}")
        match = _LINE_RE.match(line)
        if not match:
            raise InputError(f"invalid VPL line format at line {line_number}")
        code, chapter_text, verse_text, verse_text_value = match.groups()
        if code not in BLIVRE_BOOK_CODES:
            raise InputError(f"unknown BLIVRE book code at line {line_number}")
        book_index = BLIVRE_BOOK_CODES.index(code)
        if book_index < current_book_index:
            raise InputError(f"book out of canonical order at line {line_number}")
        if book_index > current_book_index:
            if book_index != current_book_index + 1:
                raise InputError(f"book skipped in canonical order at line {line_number}")
            current_book_index = book_index
            current_chapter = None
            expected_verse = 1
        chapter = int(chapter_text)
        verse = int(verse_text)
        if chapter <= 0 or verse <= 0:
            raise InputError(f"non-positive reference at line {line_number}")
        if current_chapter is None:
            if chapter != 1:
                raise InputError(f"first chapter must be 1 for {code}")
            current_chapter = 1
            expected_verse = 1
            seen_chapters.append((code, chapter))
        elif chapter == current_chapter:
            pass
        elif chapter == current_chapter + 1:
            current_chapter = chapter
            expected_verse = 1
            seen_chapters.append((code, chapter))
        else:
            raise InputError(f"chapter out of order or skipped for {code}")
        if verse != expected_verse:
            raise InputError(f"verse out of order, duplicate, or skipped for {code} {chapter}")
        if not verse_text_value.strip():
            raise InputError(f"empty verse text at line {line_number}")
        key = (code, chapter)
        chapter_counts[key] = chapter_counts.get(key, 0) + 1
        expected_verse += 1
        rows.append({
            "book_id": BOOK_IDS[book_index],
            "chapter": chapter,
            "verse": verse,
            "text": verse_text_value,
        })

    if current_book_index != len(BLIVRE_BOOK_CODES) - 1:
        raise InputError("VPL source does not contain all 66 canonical books")
    if require_official_totals:
        if len(seen_chapters) != EXPECTED_CHAPTER_COUNT:
            raise InputError(
                f"expected {EXPECTED_CHAPTER_COUNT} chapters, found {len(seen_chapters)}"
            )
        if len(rows) != EXPECTED_VERSE_COUNT:
            raise InputError(f"expected {EXPECTED_VERSE_COUNT} verses, found {len(rows)}")
    return rows


def build_manifest(rows: list[dict[str, Any]]) -> dict[str, Any]:
    chapters_by_book: dict[str, list[int]] = {}
    order: list[str] = []
    for row in rows:
        book_id = row["book_id"]
        if book_id not in chapters_by_book:
            chapters_by_book[book_id] = []
            order.append(book_id)
        chapters = chapters_by_book[book_id]
        while len(chapters) < row["chapter"]:
            chapters.append(0)
        chapters[row["chapter"] - 1] += 1
    if order != list(BOOK_IDS):
        raise InputError("manifest must list exactly the 66 canonical books in order")
    return {
        "books": [
            {"book_id": book_id, "chapters": chapters_by_book[book_id]}
            for book_id in BOOK_IDS
        ],
    }


def validate_paths(vpl_path: Path, source_output: Path, manifest_output: Path) -> None:
    try:
        resolved = [path.resolve() for path in (vpl_path, source_output, manifest_output)]
    except (OSError, RuntimeError) as exc:
        raise InputError("could not resolve input and output paths") from exc
    if len(set(resolved)) != len(resolved):
        raise InputError("input, source output, and manifest output paths must be distinct")


def write_atomic(path: Path, payload: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp_path: str | None = None
    try:
        with tempfile.NamedTemporaryFile(dir=path.parent, prefix=f".{path.name}.", delete=False) as stream:
            temp_path = stream.name
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(temp_path, 0o600)
        os.replace(temp_path, path)
    finally:
        if temp_path and os.path.exists(temp_path):
            os.unlink(temp_path)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--vpl", required=True, type=Path, help="official BLIVRE N4 VPL text file")
    parser.add_argument("--source-output", required=True, type=Path, help="local source JSON outside Git")
    parser.add_argument("--manifest-output", required=True, type=Path, help="local manifest JSON outside Git")
    args = parser.parse_args(argv)
    try:
        validate_paths(args.vpl, args.source_output, args.manifest_output)
        try:
            text = args.vpl.read_text(encoding="utf-8-sig")
        except (OSError, UnicodeError) as exc:
            raise InputError(f"could not read UTF-8 VPL file from {args.vpl}") from exc
        rows = parse_vpl(text)
        source_payload = {"verses": rows}
        manifest_payload = build_manifest(rows)
        write_atomic(
            args.source_output,
            (json.dumps(source_payload, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8"),
        )
        write_atomic(
            args.manifest_output,
            (json.dumps(manifest_payload, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8"),
        )
    except (InputError, OSError, TypeError) as exc:
        print(f"BLIVRE source preparation failed: {exc}", file=sys.stderr)
        return 1
    print(f"wrote local source input to {args.source_output}")
    print(f"wrote local manifest input to {args.manifest_output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
