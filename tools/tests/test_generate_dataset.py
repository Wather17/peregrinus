import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import generate_dataset


ROOT = Path(__file__).resolve().parent
FIXTURES = ROOT / "fixtures"


def fixture_data():
    source = json.loads((FIXTURES / "synthetic-test-only.json").read_text(encoding="utf-8"))
    manifest = json.loads((FIXTURES / "synthetic-test-only-manifest.json").read_text(encoding="utf-8"))
    return source, manifest


class GenerateDatasetTests(unittest.TestCase):
    def test_schema_book_ids_match_all_generated_books(self):
        schema = json.loads((ROOT.parent / "corpus_schema.json").read_text(encoding="utf-8"))
        book_schema = schema["properties"]["books"]
        item_schema = book_schema["items"]
        allowed_ids = item_schema["properties"]["book_id"]["enum"]
        source, manifest = fixture_data()
        result = generate_dataset.build_dataset(source, manifest)

        self.assertEqual(list(generate_dataset.BOOK_IDS), allowed_ids)
        self.assertEqual(66, book_schema["minItems"])
        self.assertEqual(66, book_schema["maxItems"])
        self.assertEqual(allowed_ids, [book["book_id"] for book in result["books"]])
        self.assertEqual(list(range(1, 67)), [book["canonical_order"] for book in result["books"]])
        for book in result["books"]:
            self.assertIn(book["book_id"], allowed_ids)

    def test_builds_all_66_books_in_canonical_order_and_full_coverage(self):
        source, manifest = fixture_data()
        result = generate_dataset.build_dataset(source, manifest)
        books = result["books"]
        self.assertEqual(66, len(books))
        self.assertEqual(list(generate_dataset.BOOK_IDS), [book["book_id"] for book in books])
        self.assertEqual(list(range(1, 67)), [book["canonical_order"] for book in books])
        self.assertTrue(all(book["chapters"][0]["verses"][0]["word_count"] == 2 for book in books))
        self.assertNotIn("synthetic placeholder", json.dumps(result))

    def test_repeated_generation_is_byte_identical(self):
        source, manifest = fixture_data()
        one = json.dumps(generate_dataset.build_dataset(source, manifest), separators=(",", ":")).encode()
        two = json.dumps(generate_dataset.build_dataset(source, manifest), separators=(",", ":")).encode()
        self.assertEqual(one, two)

    def test_rejects_duplicate_and_out_of_bounds_rows(self):
        source, manifest = fixture_data()
        duplicate = copy.deepcopy(source)
        duplicate["verses"].append(copy.deepcopy(duplicate["verses"][0]))
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(duplicate, manifest)
        outside = copy.deepcopy(source)
        outside["verses"][0]["verse"] = 2
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(outside, manifest)

    def test_rejects_incomplete_coverage_and_invalid_manifest(self):
        source, manifest = fixture_data()
        source["verses"].pop()
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(source, manifest)
        wrong_order = copy.deepcopy(manifest)
        wrong_order["books"][0], wrong_order["books"][1] = wrong_order["books"][1], wrong_order["books"][0]
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(fixture_data()[0], wrong_order)

    def test_rejects_blank_text_and_boolean_coordinates(self):
        source, manifest = fixture_data()
        source["verses"][0]["text"] = "  \n"
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(source, manifest)
        source, manifest = fixture_data()
        source["verses"][0]["chapter"] = True
        with self.assertRaises(generate_dataset.InputError):
            generate_dataset.build_dataset(source, manifest)

    def test_invalid_input_does_not_replace_valid_output_or_log_source_text(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            source, manifest = fixture_data()
            source["verses"][0]["text"] = "private source marker"
            source_path, manifest_path, output = root / "source.json", root / "manifest.json", root / "out.json"
            source["verses"].pop()
            source_path.write_text(json.dumps(source), encoding="utf-8")
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            output.write_bytes(b"previous valid output")
            stderr = __import__("io").StringIO()
            with mock.patch("sys.stderr", stderr):
                result = generate_dataset.main([
                    "--input", str(source_path), "--manifest", str(manifest_path), "--output", str(output)
                ])
            self.assertEqual(1, result)
            self.assertEqual(b"previous valid output", output.read_bytes())
            self.assertNotIn("private source marker", stderr.getvalue())

    def test_atomic_replace_failure_preserves_existing_output(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            output = Path(temp_dir) / "corpus.json"
            output.write_bytes(b"previous")
            with mock.patch("generate_dataset.os.replace", side_effect=OSError("simulated")):
                with self.assertRaises(OSError):
                    generate_dataset.write_atomic(output, b"next")
            self.assertEqual(b"previous", output.read_bytes())

    def test_output_collisions_preserve_both_input_files_byte_for_byte(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            source, manifest = fixture_data()
            source_path, manifest_path = root / "source.json", root / "manifest.json"
            source_path.write_text(json.dumps(source), encoding="utf-8")
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            for output in (source_path, manifest_path):
                with self.subTest(output=output.name):
                    source_before = source_path.read_bytes()
                    manifest_before = manifest_path.read_bytes()
                    result = generate_dataset.main([
                        "--input", str(source_path), "--manifest", str(manifest_path), "--output", str(output)
                    ])
                    self.assertEqual(1, result)
                    self.assertEqual(source_before, source_path.read_bytes())
                    self.assertEqual(manifest_before, manifest_path.read_bytes())

    def test_output_symlink_collision_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            source, manifest = fixture_data()
            source_path, manifest_path = root / "source.json", root / "manifest.json"
            alias_path = root / "source-alias.json"
            source_path.write_text(json.dumps(source), encoding="utf-8")
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
            alias_path.symlink_to(source_path)
            source_before = source_path.read_bytes()
            result = generate_dataset.main([
                "--input", str(source_path), "--manifest", str(manifest_path), "--output", str(alias_path)
            ])
            self.assertEqual(1, result)
            self.assertEqual(source_before, source_path.read_bytes())


if __name__ == "__main__":
    unittest.main()
