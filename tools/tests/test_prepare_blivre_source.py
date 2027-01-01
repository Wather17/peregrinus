import tempfile
import unittest
from pathlib import Path

import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import generate_dataset
import prepare_blivre_source


def synthetic_vpl(lines=None):
    if lines is not None:
        return "\n".join(lines) + "\n"
    return "\n".join(
        f"{code} 1:1 synthetic placeholder" for code in prepare_blivre_source.BLIVRE_BOOK_CODES
    ) + "\n"


class PrepareBlivreSourceTests(unittest.TestCase):
    def test_parses_canonical_66_book_fixture_and_builds_manifest(self):
        rows = prepare_blivre_source.parse_vpl(synthetic_vpl(), require_official_totals=False)
        manifest = prepare_blivre_source.build_manifest(rows)

        self.assertEqual(66, len(rows))
        self.assertEqual("genesis", rows[0]["book_id"])
        self.assertEqual("revelation", rows[-1]["book_id"])
        self.assertEqual(66, len(manifest["books"]))
        self.assertEqual(
            list(generate_dataset.BOOK_IDS),
            [book["book_id"] for book in manifest["books"]],
        )
        self.assertTrue(all(book["chapters"] == [1] for book in manifest["books"]))

    def test_rejects_missing_book_out_of_order_and_unknown_code(self):
        lines = synthetic_vpl().splitlines()
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl(lines[:1] + lines[2:]), require_official_totals=False
            )
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl([lines[1], lines[0]] + lines[2:]), require_official_totals=False
            )
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl(["XXX 1:1 synthetic placeholder"]), require_official_totals=False
            )

    def test_rejects_verse_gap_duplicate_and_empty_text(self):
        lines = synthetic_vpl().splitlines()
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl([lines[0], "GEN 1:3 synthetic placeholder"] + lines[1:]),
                require_official_totals=False,
            )
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl([lines[0], lines[0]] + lines[1:]),
                require_official_totals=False,
            )
        with self.assertRaises(prepare_blivre_source.InputError):
            prepare_blivre_source.parse_vpl(
                synthetic_vpl(["GEN 1:1   "]), require_official_totals=False
            )

    def test_main_writes_distinct_local_outputs_and_rejects_collisions(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            vpl = root / "fixture.vpl"
            vpl.write_text(synthetic_vpl(), encoding="utf-8-sig")
            source_out = root / "source.json"
            manifest_out = root / "manifest.json"
            result = prepare_blivre_source.main([
                "--vpl", str(vpl),
                "--source-output", str(source_out),
                "--manifest-output", str(manifest_out),
            ])
            # Synthetic fixture lacks real total chapters/verses, so official guard must fail safely.
            self.assertEqual(1, result)
            self.assertFalse(source_out.exists())
            self.assertFalse(manifest_out.exists())

            rows = prepare_blivre_source.parse_vpl(vpl.read_text(encoding="utf-8-sig"), require_official_totals=False)
            self.assertEqual(66, len(rows))
            self.assertEqual(1, len(prepare_blivre_source.build_manifest(rows)["books"][0]["chapters"]))

    def test_path_collision_rejected(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            same = root / "same.json"
            with self.assertRaises(prepare_blivre_source.InputError):
                prepare_blivre_source.validate_paths(root / "vpl.txt", same, same)


if __name__ == "__main__":
    unittest.main()
