#!/usr/bin/env bash
set -euo pipefail

# Each instrumentation invocation starts a new app process. Keep the failed entry on disk between them.
outputs=android/app/build/outputs
package=com.example.piliplus.compose
test_case='com.example.piliplus.OfflineRemovalTest#failedCourseSegmentCanRetryFromQueueWithOriginalSelection'
multipart_test='com.example.piliplus.OfflineRemovalTest#partiallyIndexedMediaCanRetryFromQueueWithoutReplacingCompletedPart'
mkdir -p "$outputs/offline-restart"
adb install -r -t "$outputs/apk/debug/app-debug.apk"
adb install -r -t "$outputs/apk/androidTest/debug/app-debug-androidTest.apk"

for phase in write read; do
    report="$outputs/offline-restart/$phase.txt"
    adb shell am force-stop "$package"
    adb shell am instrument -w -e class "$test_case" -e cachePhase "$phase" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report"
    grep -Eq '^OK \(1 test\)[[:space:]]*$' "$report"
done

# Finish the course fixture (and remove its pending row) before reusing the download queue.
for phase in write read; do
    report="$outputs/offline-restart/multipart-$phase.txt"
    adb shell am force-stop "$package"
    adb shell am instrument -w -e class "$multipart_test" -e multipartPhase "$phase" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report"
    grep -Eq '^OK \(1 test\)[[:space:]]*$' "$report"
done
