#!/bin/sh
set -eu

# Print only test boundaries so a timeout leaves the active test in the job log.
adb logcat -T 1 -v raw -e '^(started|finished): [A-Za-z0-9_]+\(vn\.tuivoz\.app\.[A-Za-z0-9_]+\)$' -s TestRunner:I &
trace=$!
trap 'kill "$trace" 2>/dev/null || true' EXIT

./gradlew --build-cache --dependency-verification=strict \
    -Pandroid.testInstrumentationRunnerArguments.numShards="$1" \
    -Pandroid.testInstrumentationRunnerArguments.shardIndex="$2" \
    :app:connectedDebugAndroidTest --rerun
