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
reports="$outputs/offline-restart"
# Clearing app state is safe only on the disposable Actions emulator.
[[ ${GITHUB_ACTIONS:-} == true && $(adb get-serialno) == emulator-* ]] || exit 1
if [[ -e "$reports" ]]; then
    previous=$(mktemp -d)
    mv -- "$reports" "$previous/"
fi
mkdir -p "$reports"
adb install -r -t "$outputs/apk/debug/app-debug.apk"
adb install -r -t "$outputs/apk/androidTest/debug/app-debug-androidTest.apk"

failed=0
run_phase() {
    local test_case=$1 argument=$2 phase=$3 report=$4 status_key=$5 marker
    adb shell am force-stop "$package" || return 1
    adb shell am instrument -w -e class "$test_case" -e "$argument" "$phase" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report" || return 1
    grep -Eq '^OK \(1 test\)[[:space:]]*$' "$report" || return 1
    if [[ -n "$status_key" ]]; then
        # AndroidJUnitRunner can print its class prefix without a trailing newline.
        marker="INSTRUMENTATION_STATUS: ${status_key}_phase=$phase"
        grep -Fxq -e "$marker" -e "${test_case%#*}:$marker" "$report" || return 1
    fi
    if [[ $status_key == queue_* ]]; then
        local pid writer
        pid=$(queue_pid "$report" "$status_key") || return 1
        [[ $pid =~ ^[1-9][0-9]*$ ]] || return 1
        if [[ $phase == read ]]; then
            writer=$(queue_pid "${report%read.txt}write.txt" "$status_key") || return 1
            [[ $writer =~ ^[1-9][0-9]*$ && $pid != "$writer" ]] || return 1
        fi
    fi
}

queue_pid() {
    sed -n -E "s/^(com[.]example[.]piliplus[.]OfflineQueueRestartTest:)?INSTRUMENTATION_STATUS: ${2}_pid=([0-9]+)$/\2/p" "$1"
}

verify_restart() {
    local test_case=$1 argument=$2 prefix=$3 status_key=${4:-}
    local write=not-run read=not-run
    # Leave the host's connected XML intact. Preserve device data only within this pair.
    if adb shell pm clear "$package" | tr -d '\r' | grep -Fxq Success; then
        write=failed
        if run_phase "$test_case" "$argument" write "$reports/${prefix}write.txt" "$status_key"; then
            write=passed
            read=failed
            if run_phase "$test_case" "$argument" read "$reports/${prefix}read.txt" "$status_key"; then
                read=passed
            fi
        fi
    fi
    echo "$test_case write=$write read=$read" | tee -a "$reports/status.txt"
    if [[ $read != passed ]]; then failed=1; fi
}

verify_restart "$queue_test" cachePhase ""
verify_restart "$multipart_test" multipartPhase multipart-
verify_restart "$multipart_cancel_test" multipartCancelPhase multipart-cancel-
verify_restart "$reset_test" resetPhase reset-
verify_restart "$restore_test" restorePhase restore-
verify_restart "$profile_reset_test" profileResetPhase profile-reset- profile_reset
verify_restart 'com.example.piliplus.OfflineQueueRestartTest#completedIndexedDownloadStartsRestoredWaiter' queueHandoffPhase queue-complete- queue_complete
verify_restart 'com.example.piliplus.OfflineQueueRestartTest#removedIndexedDownloadStartsRestoredWaiter' queueHandoffPhase queue-remove- queue_remove
exit "$failed"
