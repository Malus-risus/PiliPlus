#!/usr/bin/env bash
set -euo pipefail

# Each fixture owns the app state from its write phase through its read in a fresh process.
outputs=android/app/build/outputs
package=com.example.piliplus.compose
queue_test='com.example.piliplus.OfflineRemovalTest#failedCourseSegmentCanRetryFromQueueWithOriginalSelection'
reset_test='com.example.piliplus.AboutResetTest#failedSearchDeletionStillRetiresOfflineProgressAndPreservesDownloads'
profile_reset_test='com.example.piliplus.AboutResetTest#failedCacheDeletionRetiresProfilesAndClearsTheOtherStores'
restore_test='com.example.piliplus.LegacyHistoryResetTest#emptyRestoredVideoBoxSurvivesLegacyRetry'
multipart_test='com.example.piliplus.OfflineRemovalTest#partiallyIndexedMediaCanRetryFromQueueWithoutReplacingCompletedPart'
multipart_cancel_test='com.example.piliplus.OfflineRemovalTest#cancellingPartialMediaCleansCacheAndKeepsWatchProgress'
mkdir -p "$outputs/offline-restart"
adb install -r -t "$outputs/apk/debug/app-debug.apk"
adb install -r -t "$outputs/apk/androidTest/debug/app-debug-androidTest.apk"

verify_restart() {
    local test_case=$1 argument=$2 prefix=$3 phase report marker
    for phase in write read; do
        report="$outputs/offline-restart/$prefix$phase.txt"
        adb shell am force-stop "$package"
        adb shell am instrument -w -e class "$test_case" -e "$argument" "$phase" \
            "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report"
        grep -Eq '^OK \(1 test\)[[:space:]]*$' "$report"
        if [[ "$argument" == profileResetPhase ]]; then
            # AndroidJUnitRunner can print its class prefix without a trailing newline.
            marker="INSTRUMENTATION_STATUS: profile_reset_phase=$phase"
            grep -Fxq -e "$marker" -e "${test_case%#*}:$marker" "$report"
        fi
    done
}

verify_restart "$queue_test" cachePhase ""
verify_restart "$multipart_test" multipartPhase multipart-
verify_restart "$multipart_cancel_test" multipartCancelPhase multipart-cancel-
verify_restart "$reset_test" resetPhase reset-
verify_restart "$restore_test" restorePhase restore-
verify_restart "$profile_reset_test" profileResetPhase profile-reset-
