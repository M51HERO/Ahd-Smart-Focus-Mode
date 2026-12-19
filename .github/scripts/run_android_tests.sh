#!/usr/bin/env bash
set -euo pipefail
mkdir -p artifacts
trap 'adb logcat -d > artifacts/android-logcat.txt || true' EXIT
adb logcat -c
gradle --no-daemon -p android :app:connectedDebugAndroidTest
