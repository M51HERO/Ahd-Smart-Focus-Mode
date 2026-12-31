"""Synthetic numeric inputs only; exercise the CLI without writing evidence files."""

from io import StringIO
import json
import unittest
from unittest.mock import patch

from evaluate_face_acceptance import main


def sample(total=50, conditions=5, misses=2):
    return {
        "comparisons": {"OWNER": 99, "NOT_OWNER": 1, "UNVERIFIABLE": 2},
        "sessions": [
            {"condition": index % conditions + 1, "first_owner_seconds": None if index < misses else 5.0}
            for index in range(total)
        ],
        "participants": [{"attempts": 39, "false_locks": 0}, {"attempts": 1, "false_locks": 0}],
    }


class FaceAcceptanceTest(unittest.TestCase):
    def check_cli(self, data, expected):
        text = data if isinstance(data, str) else json.dumps(data)
        with patch("sys.stdin", StringIO(text)), patch("sys.stdout", StringIO()) as output, \
                patch("sys.stderr", StringIO()) as errors:
            if expected == 2:
                with self.assertRaises(SystemExit) as raised:
                    main([])
                self.assertEqual(2, raised.exception.code)
                self.assertEqual("", output.getvalue())
                self.assertNotIn("PRIVATE_MARKER", errors.getvalue())
                return errors.getvalue()
            self.assertEqual(expected, main([]))
            self.assertEqual("", errors.getvalue())
            self.assertIn("not a release decision", output.getvalue())
            return output.getvalue()

    def test_minimum_counts_and_inclusive_five_seconds(self):
        report = self.check_cli(sample(), 0)
        self.assertIn("Face metrics only: PASS", report)
        self.assertIn("Completed comparisons: 100", report)
        self.assertIn("UNVERIFIABLE 2", report)
        self.assertIn("48/50 (96.00%); no OWNER: 2; conditions: 5", report)
        self.assertIn("40 (39 + 1); false locks: 0", report)

    def test_exact_95_percent_and_just_over_five_seconds(self):
        data = sample(total=60, misses=3)
        data["sessions"][3]["first_owner_seconds"] = 0
        self.assertIn("57/60 (95.00%)", self.check_cli(data, 0))
        late = json.dumps(data).replace("5.0", "5.00000000000000001", 1)
        self.assertIn("56/60", self.check_cli(late, 1))

    def test_no_owner_is_in_denominator(self):
        self.assertIn("47/50 (94.00%)", self.check_cli(sample(misses=3), 1))
        self.assertIn("0/50 (0.00%)", self.check_cli(sample(misses=50), 1))

    def test_insufficient_sessions_or_conditions(self):
        for data in (sample(total=49), sample(conditions=4), sample(total=0)):
            self.assertIn("INSUFFICIENT: need 50", self.check_cli(data, 3))

    def test_unknown_does_not_complete_comparison(self):
        data = sample()
        data["comparisons"]["OWNER"] -= 1
        self.assertIn("INSUFFICIENT: need 100", self.check_cli(data, 3))

    def test_attempt_total_and_two_participants_required(self):
        for first, second in ((38, 1), (40, 0)):
            data = sample()
            data["participants"][0]["attempts"] = first
            data["participants"][1]["attempts"] = second
            self.assertIn("INSUFFICIENT: need 40", self.check_cli(data, 3))

    def test_false_lock_fails_even_with_other_evidence_missing(self):
        for total in (50, 0):
            data = sample(total=total)
            data["participants"][1]["false_locks"] = 1
            self.assertIn("FAIL: expected zero false locks", self.check_cli(data, 1))

    def test_reject_invalid_numbers(self):
        for value in (-1, True, "PRIVATE_MARKER", float("nan"), float("inf")):
            for key in ("condition", "first_owner_seconds"):
                data = sample()
                data["sessions"][0][key] = value
                self.assertIn(key, self.check_cli(data, 2))
        for value in (-1, False, 1.5, "1", None):
            data = sample()
            data["comparisons"]["OWNER"] = value
            self.assertIn("comparisons.OWNER", self.check_cli(data, 2))

    def test_reject_invalid_participant_data(self):
        data = sample()
        data["participants"][1]["false_locks"] = 2
        self.assertIn("exceeds attempts", self.check_cli(data, 2))
        data["participants"].pop()
        self.assertIn("two anonymous slots", self.check_cli(data, 2))

    def test_reject_bad_json_and_unexpected_fields_without_echo(self):
        for text in ("", "{PRIVATE_MARKER", "[]", "{}", '{"PRIVATE_MARKER":1,"PRIVATE_MARKER":2}'):
            self.check_cli(text, 2)
        data = sample()
        data["sessions"][0]["PRIVATE_MARKER"] = "PRIVATE_MARKER"
        self.assertIn("sessions[0]", self.check_cli(data, 2))
        data = sample()
        del data["sessions"][0]["first_owner_seconds"]
        self.assertIn("first_owner_seconds", self.check_cli(data, 2))


if __name__ == "__main__":
    unittest.main()
