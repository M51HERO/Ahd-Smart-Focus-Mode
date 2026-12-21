"""Require complete, passing instrumentation evidence before accepting CI."""

from pathlib import Path
import xml.etree.ElementTree as ET

REQUIRED_TESTS = {
    "guardianButtonsStartAndIntentionallyStopTheForegroundService",
    "mainActivityLaunchesWithAnAttachedContext",
    "mainActivityRecreatesAndLoadsPersistedHeartbeat",
    "cancelledPermissionResultDoesNotStartGuardian",
    "cancelledCameraPermissionDoesNotActivateVisiblePreview",
    "freshHeartbeatKeepsGuardianRunningWithoutAStaleAlert",
    "staleHeartbeatMarksGuardianStoppedAndPostsAnAlert",
    "repeatedStaleChecksAreIdempotentForTheSameHeartbeat",
    "disabledMonitorDoesNotReportAnIntentionallyStoppedService",
}
TEST_CLASS = "io.github.m51hero.covenant.GuardianRuntimeTest"


def verify(directory: Path) -> set[str]:
    reports = sorted(directory.rglob("TEST-*.xml"))
    if not reports:
        raise ValueError("No Android instrumented test XML reports were produced.")
    names: set[str] = set()
    for path in reports:
        root = ET.parse(path).getroot()
        for suite in root.iter("testsuite"):
            if any(int(suite.get(key, "0")) for key in ("failures", "errors", "skipped")):
                raise ValueError(f"Android test suite did not pass: {path}")
        for case in root.iter("testcase"):
            name = case.get("name", "<unnamed>")
            if any(case.find(tag) is not None for tag in ("failure", "error", "skipped")):
                raise ValueError(f"Android test did not pass: {name} ({path})")
            if case.get("classname") == TEST_CLASS:
                names.add(name)
    missing = REQUIRED_TESTS - names
    if missing:
        raise ValueError(f"Missing required Android tests: {', '.join(sorted(missing))}")
    return names


if __name__ == "__main__":
    try:
        result = verify(Path("android/app/build/outputs/androidTest-results"))
    except (ValueError, ET.ParseError, OSError) as error:
        raise SystemExit(str(error)) from error
    print(f"Verified {len(result)} required passing Android tests: {', '.join(sorted(result))}")
