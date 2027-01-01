import contextlib
import io
import tempfile
import unittest
from pathlib import Path

from verify_kover_core_data import count_target_lines, main, verify


class KoverCoreDataVerifierTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.report = Path(self.temp_dir.name) / "report.xml"

    def tearDown(self):
        self.temp_dir.cleanup()

    def write_report(self, xml: str) -> None:
        self.report.write_text(xml, encoding="utf-8")

    def run_cli(self, *args: str) -> tuple[int, str]:
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = main(list(args))
        return code, stderr.getvalue()

    def test_counts_only_data_and_domain_source_lines(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/data">
                <class name="A">
                  <counter type="LINE" covered="1" missed="1"/>
                </class>
              </package>
              <package name="org/peregrinus/app/domain">
                <class name="B">
                  <counter type="LINE" covered="1" missed="0"/>
                </class>
              </package>
              <package name="org/peregrinus/app/feature/today">
                <class name="Screen">
                  <counter type="LINE" covered="1" missed="0"/>
                </class>
              </package>
            </report>"""
        )

        self.assertEqual((2, 3), count_target_lines(self.report))
        self.assertTrue(verify(self.report, minimum_percent=60))
        self.assertFalse(verify(self.report, minimum_percent=70))

    def test_below_minimum_returns_failure_exit_code(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/data">
                <class name="A">
                  <counter type="LINE" covered="8" missed="2"/>
                </class>
              </package>
            </report>"""
        )

        code, stderr = self.run_cli(str(self.report), "--minimum", "90")
        self.assertEqual(1, code)
        self.assertEqual("", stderr)

    def test_default_minimum_is_eighty_percent(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/data">
                <class name="A">
                  <counter type="LINE" covered="8" missed="2"/>
                </class>
              </package>
            </report>"""
        )

        code, stderr = self.run_cli(str(self.report))
        self.assertEqual(0, code)
        self.assertEqual("", stderr)

    def test_above_minimum_returns_success_exit_code(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/domain">
                <class name="A">
                  <counter type="LINE" covered="9" missed="1"/>
                </class>
              </package>
            </report>"""
        )

        code, stderr = self.run_cli(str(self.report), "--minimum", "90")
        self.assertEqual(0, code)
        self.assertEqual("", stderr)

    def test_empty_target_is_not_a_false_positive(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/feature/today">
                <class name="Screen">
                  <counter type="LINE" covered="1" missed="0"/>
                </class>
              </package>
            </report>"""
        )

        self.assertEqual((0, 0), count_target_lines(self.report))
        code, stderr = self.run_cli(str(self.report))
        self.assertEqual(1, code)
        self.assertIn("no target lines", stderr)

    def test_invalid_xml_is_reported_as_error(self):
        self.write_report("<report><package")

        code, stderr = self.run_cli(str(self.report))
        self.assertEqual(2, code)
        self.assertIn("Unable to verify", stderr)

    def test_invalid_minimum_is_reported_as_error(self):
        self.write_report(
            """<report>
              <package name="org/peregrinus/app/data">
                <class name="A">
                  <counter type="LINE" covered="1" missed="0"/>
                </class>
              </package>
            </report>"""
        )

        for invalid in ("0", "-1", "100.1"):
            code, stderr = self.run_cli(str(self.report), "--minimum", invalid)
            self.assertEqual(2, code, invalid)
            self.assertIn("Unable to verify", stderr)

    def test_missing_report_is_reported_as_error(self):
        with self.assertRaises(FileNotFoundError):
            count_target_lines(self.report)
        code, stderr = self.run_cli(str(self.report))
        self.assertEqual(2, code)
        self.assertIn("Unable to verify", stderr)


if __name__ == "__main__":
    unittest.main()
