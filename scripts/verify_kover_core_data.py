#!/usr/bin/env python3
"""Verify Kover XML line coverage for the Peregrinus data and domain packages."""

from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

TARGET_PACKAGE_PREFIXES = (
    "org/peregrinus/app/data",
    "org/peregrinus/app/domain",
)


def is_target_package(package_name: str) -> bool:
    return any(
        package_name == prefix or package_name.startswith(f"{prefix}/")
        for prefix in TARGET_PACKAGE_PREFIXES
    )


def count_target_lines(report_path: Path) -> tuple[int, int]:
    """Return (covered lines, total lines) in data/domain packages."""
    root = ET.parse(report_path).getroot()
    covered = 0
    total = 0

    for package in root.findall("package"):
        package_name = package.get("name", "")
        if not is_target_package(package_name):
            continue

        for class_report in package.findall("class"):
            line_counter = next(
                (
                    counter
                    for counter in class_report.findall("counter")
                    if counter.get("type") == "LINE"
                ),
                None,
            )
            if line_counter is None:
                continue
            covered += int(line_counter.get("covered", "0"))
            total += int(line_counter.get("covered", "0"))
            total += int(line_counter.get("missed", "0"))

    return covered, total


def verify(report_path: Path, minimum_percent: float = 80.0) -> bool:
    if not 0 < minimum_percent <= 100:
        raise ValueError("minimum coverage must be greater than 0 and at most 100")

    covered, total = count_target_lines(report_path)
    if total == 0:
        print("Kover data/domain coverage: no target lines found in report", file=sys.stderr)
        return False

    percentage = covered * 100.0 / total
    print(
        f"Kover data/domain line coverage: {covered}/{total} "
        f"({percentage:.2f}%, minimum {minimum_percent:g}%)"
    )
    return percentage >= minimum_percent


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path, help="path to the Kover XML report")
    parser.add_argument(
        "--minimum",
        type=float,
        default=80.0,
        help="required coverage percentage (default: 80)",
    )
    args = parser.parse_args(argv)

    try:
        passed = verify(args.report, args.minimum)
    except (ET.ParseError, OSError, ValueError) as error:
        print(f"Unable to verify Kover data/domain coverage: {error}", file=sys.stderr)
        return 2
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
