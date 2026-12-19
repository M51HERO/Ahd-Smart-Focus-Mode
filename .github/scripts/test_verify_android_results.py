"""Check that the CI evidence gate cannot accept incomplete or failed reports."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

from verify_android_results import REQUIRED_TESTS, TEST_CLASS, verify


class EvidenceGateTest(unittest.TestCase):
    def write_report(self, directory, names=REQUIRED_TESTS, outcome=None, classname=TEST_CLASS):
        suite = ET.Element("testsuite", tests=str(len(names)), failures="0", errors="0", skipped="0")
        for name in sorted(names):
            case = ET.SubElement(suite, "testcase", name=name, classname=classname)
            if outcome:
                ET.SubElement(case, outcome)
                outcome = None
        ET.ElementTree(suite).write(Path(directory) / "TEST-runtime.xml")

    def test_complete_report_passes(self):
        with TemporaryDirectory() as directory:
            self.write_report(directory)
            self.assertEqual(REQUIRED_TESTS, verify(Path(directory)))

    def test_absent_empty_partial_and_wrong_class_fail(self):
        with TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                verify(Path(directory))
            for names in (set(), REQUIRED_TESTS - {min(REQUIRED_TESTS)}):
                self.write_report(directory, names=names)
                with self.assertRaises(ValueError):
                    verify(Path(directory))
            self.write_report(directory, classname="UnrelatedTest")
            with self.assertRaises(ValueError):
                verify(Path(directory))

    def test_failed_errored_and_skipped_cases_fail(self):
        with TemporaryDirectory() as directory:
            for outcome in ("failure", "error", "skipped"):
                self.write_report(directory, outcome=outcome)
                with self.assertRaises(ValueError):
                    verify(Path(directory))

    def test_suite_level_failure_without_testcase_fails(self):
        with TemporaryDirectory() as directory:
            self.write_report(directory)
            ET.ElementTree(ET.Element("testsuite", errors="1")).write(Path(directory) / "TEST-runner.xml")
            with self.assertRaises(ValueError):
                verify(Path(directory))


if __name__ == "__main__":
    unittest.main()
