"""Check that the CI evidence gate cannot accept incomplete or failed reports."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

from verify_android_results import BRIDGE_TESTS, REQUIRED_TESTS, REQUIRED_TESTS_BY_CLASS, TEST_CLASS, verify


class EvidenceGateTest(unittest.TestCase):
    def write_report(self, directory, names_by_class=REQUIRED_TESTS_BY_CLASS, outcome=None, classname=None):
        if classname is not None:
            names_by_class = {classname: set().union(*names_by_class.values())}
        suite = ET.Element("testsuite", tests=str(sum(len(names) for names in names_by_class.values())), failures="0", errors="0", skipped="0")
        for report_class, names in names_by_class.items():
            for name in sorted(names):
                case = ET.SubElement(suite, "testcase", name=name, classname=report_class)
                if outcome:
                    ET.SubElement(case, outcome)
                    outcome = None
        ET.ElementTree(suite).write(Path(directory) / "TEST-runtime.xml")

    def test_complete_report_passes(self):
        with TemporaryDirectory() as directory:
            self.write_report(directory)
            self.assertEqual(REQUIRED_TESTS, verify(Path(directory)))

    def test_bridge_requires_both_passing_jvm_cases(self):
        expected = {"planReceiptAndExemptionAcrossLocalMidnight", "recoversAfterLostPollReceiptAndConfirmation"}
        with TemporaryDirectory() as directory:
            self.write_report(directory)
            with self.assertRaises(ValueError):
                verify(Path(directory), BRIDGE_TESTS)
            for name in expected:
                self.write_report(directory, {"io.github.m51hero.covenant.WindowsBridgeExchangeTest": {name}})
                with self.assertRaises(ValueError):
                    verify(Path(directory), BRIDGE_TESTS)
            for outcome in ("failure", "error", "skipped"):
                self.write_report(directory, BRIDGE_TESTS, outcome)
                with self.assertRaises(ValueError):
                    verify(Path(directory), BRIDGE_TESTS)
            self.write_report(directory, BRIDGE_TESTS)
            self.assertEqual(expected, verify(Path(directory), BRIDGE_TESTS))
            with self.assertRaises(ValueError):
                verify(Path(directory))

    def test_absent_empty_partial_and_wrong_class_fail(self):
        with TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                verify(Path(directory))
            empty = {classname: set() for classname in REQUIRED_TESTS_BY_CLASS}
            partial = {classname: set(names) for classname, names in REQUIRED_TESTS_BY_CLASS.items()}
            first_class = next(iter(partial))
            partial[first_class].remove(min(partial[first_class]))
            for names_by_class in (empty, partial):
                self.write_report(directory, names_by_class=names_by_class)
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
