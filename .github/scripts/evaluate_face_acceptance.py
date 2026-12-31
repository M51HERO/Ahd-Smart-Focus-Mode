"""Calculate only the numeric face field checks in docs/M0_DEVICE_TEST.md."""

import argparse
from decimal import Decimal, InvalidOperation
import json
from pathlib import Path
import sys


FORMAT = """UTF-8 JSON example (incomplete, synthetic):
  {"comparisons": {"OWNER": 1, "NOT_OWNER": 0, "UNVERIFIABLE": 0},
   "sessions": [{"condition": 1, "first_owner_seconds": 5.0},
                {"condition": 2, "first_owner_seconds": null}],
   "participants": [{"attempts": 1, "false_locks": 0},
                    {"attempts": 0, "false_locks": 0}]}
Use counts from one build and threshold. UNVERIFIABLE is tracked separately
from completed comparisons. List each measured session once, in order. Use a
positive integer code per condition and seconds since screen-on, or null for
no OWNER. Document interrupted/unmeasurable runs separately. Use one slot per
consenting non-owner. No identities, notes, images or templates.
Exit: 0 numeric PASS, 1 FAIL, 2 invalid input, 3 INSUFFICIENT.
Neither device acceptance nor release approval is evaluated."""


def unique_fields(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("Duplicate JSON field")
    return result


def fields(record, location, *keys):
    if not isinstance(record, dict) or record.keys() != set(keys):
        raise ValueError(f"{location}: expected exactly {', '.join(keys)}")
    return [record[key] for key in keys]


def counts(record, location, *keys):
    values = fields(record, location, *keys)
    for key, value in zip(keys, values):
        if type(value) is not int or value < 0:
            raise ValueError(f"{location}.{key}: expected a nonnegative integer")
    return values


def evaluate(data):
    comparisons, sessions, participants = fields(data, "Input", "comparisons", "sessions", "participants")
    owner, other, unknown = counts(comparisons, "comparisons", "OWNER", "NOT_OWNER", "UNVERIFIABLE")
    completed = owner + other

    if not isinstance(sessions, list):
        raise ValueError("sessions: expected an array")
    conditions = set()
    timely = missed = 0
    for index, session in enumerate(sessions):
        location = f"sessions[{index}]"
        condition, seconds = fields(session, location, "condition", "first_owner_seconds")
        if type(condition) is not int or condition < 1:
            raise ValueError(f"{location}.condition: expected a positive integer code")
        conditions.add(condition)
        if seconds is None:
            missed += 1
        elif type(seconds) not in (int, Decimal) or not Decimal(seconds).is_finite() or seconds < 0:
            raise ValueError(f"{location}.first_owner_seconds: expected finite nonnegative seconds or null")
        elif seconds <= 5:
            timely += 1

    if not isinstance(participants, list) or len(participants) != 2:
        raise ValueError("participants: expected exactly two anonymous slots")
    attempts = []
    false_locks = 0
    for index, participant in enumerate(participants):
        location = f"participants[{index}]"
        trials, locks = counts(participant, location, "attempts", "false_locks")
        if locks > trials:
            raise ValueError(f"{location}.false_locks exceeds attempts")
        attempts.append(trials)
        false_locks += locks

    total = len(sessions)
    insufficient = []
    failures = []
    if completed < 100:
        insufficient.append("need 100 completed owner comparisons")
    if total < 50 or len(conditions) < 5:
        insufficient.append("need 50 measured sessions across at least 5 conditions")
    elif timely * 100 < total * 95:
        failures.append("fewer than 95% of sessions detected OWNER within 5 seconds")
    if sum(attempts) < 40 or not all(attempts):
        insufficient.append("need 40 attempts total with both participants represented")
    if false_locks:
        failures.append("expected zero false locks")

    status = "FAIL" if failures else "INSUFFICIENT" if insufficient else "PASS"
    rate = f"{100 * timely / total:.2f}%" if total else "N/A"
    lines = [
        f"Face metrics only: {status} (not a release decision)",
        f"Completed comparisons: {completed} (OWNER {owner}, NOT_OWNER {other}); UNVERIFIABLE {unknown}",
        f"OWNER within 5 seconds: {timely}/{total} ({rate}); no OWNER: {missed}; conditions: {len(conditions)}",
        f"Non-owner attempts: {sum(attempts)} ({attempts[0]} + {attempts[1]}); false locks: {false_locks}",
    ]
    lines.extend(f"FAIL: {reason}" for reason in failures)
    lines.extend(f"INSUFFICIENT: {reason}" for reason in insufficient)
    return {"PASS": 0, "FAIL": 1, "INSUFFICIENT": 3}[status], "\n".join(lines)


def main(argv=None):
    parser = argparse.ArgumentParser(
        description=__doc__, epilog=FORMAT, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("file", nargs="?", default="-", help="JSON file, or - for stdin (default)")
    args = parser.parse_args(argv)
    try:
        text = sys.stdin.read() if args.file == "-" else Path(args.file).read_text(encoding="utf-8-sig")
        data = json.loads(text, object_pairs_hook=unique_fields, parse_float=Decimal, parse_constant=Decimal)
        code, report = evaluate(data)
    except (OSError, UnicodeError):
        parser.error("Cannot read input as UTF-8")
    except (json.JSONDecodeError, InvalidOperation, RecursionError):
        parser.error("Expected valid JSON with representable numbers")
    except ValueError as error:
        parser.error(str(error))
    print(report)
    return code


if __name__ == "__main__":
    sys.exit(main())
