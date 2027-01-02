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
    local test_case=$1 argument=$2 phase=$3 report=$4 status_key=$5
    adb shell am force-stop "$package" || return 1
    adb shell am instrument -w -e class "$test_case" -e "$argument" "$phase" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report" || return 1
    # AndroidJUnitRunner may prepend the class name without a newline.
    local pid
    pid=$(awk -v prefix="${test_case%#*}:" -v key="$status_key" -v phase="$phase" '
        /^OK \(1 test\)[[:space:]]*$/ { ok++ }
        index($0, prefix) == 1 { $0 = substr($0, length(prefix) + 1) }
        $0 == "INSTRUMENTATION_STATUS: " key "_phase=" phase { matched++ }
        index($0, "INSTRUMENTATION_STATUS: " key "_pid=") == 1 { pids++; pid = substr($0, index($0, "=") + 1) }
        END {
            if (ok != 1 || matched != 1 || pids != 1 || pid !~ /^[1-9][0-9]*$/) exit 1
            print pid
        }
    ' "$report") || return 1
    if [[ $phase == write ]]; then
        writer=$pid
    else
        [[ $pid != "$writer" ]] || return 1
    fi
}

verify_restart() {
    local test_case=$1 argument=$2 prefix=$3 status_key=$4 writer=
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
    echo "$status_key $test_case write=$write read=$read" | tee -a "$reports/status.txt"
    if [[ $read != passed ]]; then failed=1; fi
}

verify_restart "$queue_test" cachePhase "" cache
verify_restart "$multipart_test" multipartPhase multipart- multipart
verify_restart "$multipart_cancel_test" multipartCancelPhase multipart-cancel- multipart_cancel
verify_restart "$reset_test" resetPhase reset- reset
verify_restart "$restore_test" restorePhase restore- restore
verify_restart "$profile_reset_test" profileResetPhase profile-reset- profile_reset
verify_restart 'com.example.piliplus.OfflineQueueRestartTest#completedIndexedDownloadStartsRestoredWaiter' queueHandoffPhase queue-complete- queue_complete
verify_restart 'com.example.piliplus.OfflineQueueRestartTest#removedIndexedDownloadStartsRestoredWaiter' queueHandoffPhase queue-remove- queue_remove
verify_restart 'com.example.piliplus.VideoHistoryReportingTest#shortPlaybackResumesFromTheReceivedHeartbeatAfterRestart' videoHistoryPhase video-history- video_history
exit "$failed"
