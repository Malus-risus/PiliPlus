# GitHub Actions verification evidence

All Kotlin/Gradle compilation, unit tests, lint, APK assembly and emulator tests run in GitHub Actions. No local compilation or test execution is permitted for this migration. Local YAML/TOML/XML parsing, source review and Git diff checks are static evidence only.

## Medal settings follow-up

[PR run 52152013113](https://github.com/Malus-risus/PiliPlus/actions/runs/52152013113), attempt 1, passed on `6775ebd6b8b79aba177ac28b7d247b61226ea9c6`. The build, both APK uploads and lint passed (10 lint XML files with no Error/Fatal). The JVM XML declares and contains 893 cases in 107 suites. API 26 and API 37.2 each report 89 app cases in 15 suites and 39 account cases in 3 suites. All counts match the test cases in the reports; there are no failures, errors or skips. Both devices passed the long inline-emote draft and guest SuperChat history regressions. The duplicate [push run 52152008802](https://github.com/Malus-risus/PiliPlus/actions/runs/52152008802) was cancelled and is not used as evidence.

This evidence does not cover later message sharing or the viewer rank panel and does not establish route parity.

## Live integration (2026-12-28 CST)

[PR run 52150923577](https://github.com/Malus-risus/PiliPlus/actions/runs/52150923577) on `8642f41f0a12c9280164139b503fafdd77b17ead` failed in Browse. The uploaded XML contains 893 cases in 107 suites with 7 failures, no errors or skips. Four medal cases reported an illegal JVM method name in `FansMedalScreenKt`, two timed out and the following reply test reported uncaught exceptions from the medal tests. All 48 live player cases passed. Both emulator suites were skipped. The duplicate [push run 52150917956](https://github.com/Malus-risus/PiliPlus/actions/runs/52150917956) was cancelled.

## Previous successful run (rechecked 2026-12-28 CST)

The recovery audit counted individual XML cases and matched every suite total. Each API ran 14 app suites and 3 account suites. The concurrent [push run 52111568606](https://github.com/Malus-risus/PiliPlus/actions/runs/52111568606) was cancelled.

[PR #1 run 52111572269](https://github.com/Malus-risus/PiliPlus/actions/runs/52111572269) passed on `cda3a8f7ef142e5ec2960d210a5c4062f05c4217`. The build, both APK uploads, all 855 JVM cases across 103 suites, and lint passed (10 reports without Error/Fatal). API 26 and 37.2 each passed 87 app and 39 account tests with no failures, errors or skips. This result predates the live editor and does not establish route-level Flutter parity.

[PR #1 run 52103828473](https://github.com/Malus-risus/PiliPlus/actions/runs/52103828473) failed on `e6744c2ba05454610942be580d7dc80f4a3f3d20`. Browse Kotlin compilation stopped at the unsupported `threshold` named argument on the Material3 refresh indicator. Both emulator jobs were skipped. The follow-up above preserves the gesture threshold and renders the indicator using the Flutter layout.

[PR #1 run 52094201380](https://github.com/Malus-risus/PiliPlus/actions/runs/52094201380) passed on `3a0c4e6a282eba1070a9c5f9a030bdde44697c9f`. The build and both APK uploads succeeded. All 822 JVM cases passed in 99 suites, including both DLNA CDN URL rewrites. Ten lint reports contain no Error or Fatal issues. The XML from each of API 26 and 37.2 contains 85 app and 39 account cases, with zero failures, errors or skips. Hardware casting and route parity remain open.

## Earlier verification

[PR #1 run 52086420157](https://github.com/Malus-risus/PiliPlus/actions/runs/52086420157) completed successfully for `352ed825b7ab6adaaf04df3a85e0d7ae625153e9`. The verification job passed compilation, APK assembly, JVM tests and lint. The reports contain 820 passed JVM tests across 98 suites and no Error/Fatal in 10 lint reports. Both API 26 and API 37.2 ran 85 app and 39 account tests each, all passing without skips. The single-picture draft preview test passed on both APIs. The predecessor [run 52071277422](https://github.com/Malus-risus/PiliPlus/actions/runs/52071277422) on `095053a74` had the same test counts but one app failure on API 37.2 in that case. These results belong to the named commits, not local or subsequent changes. See [the resume checkpoint](resume-checkpoint.md) for still-open acceptance work.

## Historical runs observed by 2026-12-22

| Run | Head commit | Observed result |
|---|---|---|
| [50792621804](https://github.com/Malus-risus/PiliPlus/actions/runs/50792621804) | `9f65cb6a8` | Failed before compilation: `sdkmanager: command not found`. |
| [50795706264](https://github.com/Malus-risus/PiliPlus/actions/runs/50795706264) | `91889eb0b` | Failed before compilation: `platforms;android-37` is not published. |
| [50798855346](https://github.com/Malus-risus/PiliPlus/actions/runs/50798855346) | `f88b1e2ab` | SDK setup succeeded and several library Kotlin compile tasks ran. Failed at `:app:processDebugResources`: the unused legacy `Ucrop.CropTheme` references absent `Theme.AppCompat.Light.NoActionBar`. No APK or emulator result. |
| [50802477837](https://github.com/Malus-risus/PiliPlus/actions/runs/50802477837) | `525368c73` | All 10 Debug Kotlin compile tasks completed; 85 JVM tests passed (11 suites, zero failures/errors/skips). Failed at player lint: PlatformScheduler requires RECEIVE_BOOT_COMPLETED. App lint, Release/R8, APK assembly and emulator results remain unverified. |
| [50821082805](https://github.com/Malus-risus/PiliPlus/actions/runs/50821082805) | `0eed99d13` | All 110 JVM tests passed (13 suites, zero failures/errors/skips), including the new WebDAV and segmented playback cases. Debug and Release Kotlin tasks completed for all 10 modules. Nine library lint reports have no Error/Fatal; app lint failed with six NewApi errors in native and legacy Flutter startup theme resources. APK uploads and both emulator jobs were skipped. Full assembly and R8 acceptance remain unverified. |
| [50835986618](https://github.com/Malus-risus/PiliPlus/actions/runs/50835986618) | `74e1011be` | Completed successfully. All 110 JVM tests passed (13 suites, zero failures/errors/skips). All 10 modules compiled Debug/Release Kotlin and have no Error/Fatal in lint. Debug/Release APK assembly and release R8 completed. API 26 and 37.2 each passed 13 device tests: 4 RootNavigation and 9 RouteIntent assertions. Both APKs and verification reports were downloaded and inspected. |
| [50878984885](https://github.com/Malus-risus/PiliPlus/actions/runs/50878984885) | `9d38bc32f` | Overall failure. The verification job passed all 150 JVM tests (18 suites, zero failures/errors/skips), all 10 Debug/Release Kotlin modules, all 10 lint reports with no Error/Fatal, both APK assemblies and release R8. API 26 executed 18 device tests: 17 passed and the live-directory ActivityScenario recreation/cleanup fixture failed after an Intent mismatch. ControllerStartPosition's 1 test and all 12 RouteIntent tests passed. API 37.2 failed before compilation or device tests while resolving the Kotlin Compose 2.5.0 plugin marker. Reports, job logs and both APKs were downloaded and inspected. |

The push and pull-request triggers share a concurrency group. Cancelled duplicate push runs are not successful verification runs. The active pull-request run must finish on the current commit before its result can be claimed.

Duplicate push run 50835974255 was cancelled. The verified debug APK for
74e1011be is 28,082,914 bytes (SHA256
`f3df037b4a41669df77f693b962ba2903b43d4cfcf13103b9a9eb4e464764210`);
the unsigned release APK is 3,430,199 bytes (SHA256
`de1e48e8de2aecb452158d0b6ec15e6e9891dbcb72dff481353398eef924628e`).
The workspace evidence records exact run, job, artifact and report paths.

## Historical verification details for 9d38bc32f

PR #1 run 50878984885 used the exact head
`9d38bc32fff7e9b46ac5ba8d5d4875ab7d411cd0`, event `pull_request`, attempt 1.
It completed with failure. Duplicate push run 50878977377 was cancelled by
the shared concurrency policy and is excluded from verification.

The successful verification job covers the committed AV metadata/stream
routing, offline progress, account-bound ordered progress saves, audio initial
position, distinct AU/BGM notices, download interactions and JVM regressions.
Its log records `BUILD SUCCESSFUL in 5m 38s`, Debug/Release assembly and R8.

API 26 ran 18 tests across three suites: ControllerStartPosition 1/1 passed,
RouteIntent 12/12 passed, and RootNavigation 4/5 passed. The original failure
occurred at `RootNavigationTest.kt:101`, in `ActivityScenario.recreate()`.
Logcat says lifecycle events were ignored because the scenario's initial
MAIN/LAUNCHER Intent differed from the Activity's stored VIEW/BROWSABLE
`bilibili://livearea` Intent after real `onNewIntent` delivery. The scenario
could not observe RESUMED; subsequent cleanup could not observe DESTROYED
and became the failure recorded in XML. This evidence identifies a fixture
tracking problem and does not establish a product route-behavior defect.
The follow-up fixture uses a separate explicit VIEW launch while preserving
real `startActivity`, recreation and Back assertions. The total remains 18
written device tests; the revised fixture awaits its own Actions results.

API 37.2 booted successfully but Gradle failed at `android/build.gradle.kts:1`
before compilation or instrumentation. It could not resolve
`org.jetbrains.kotlin.plugin.compose:org.jetbrains.kotlin.plugin.compose.gradle.plugin:2.5.0`
from Google, MavenRepo or the Gradle Central Plugin Repository. No device
tests ran and no emulator report artifact was uploaded. The log contains no
explicit HTTP/network failure code; the remote-resolution cause remains
unverified. The same head compiled in the verification and API 26 jobs.

The downloaded debug APK for 9d38bc32f is 28,148,450 bytes (SHA256
`7e05409f65df052d630af9a881ad104caa2cf53fe304b48a794695a082137580`).
The unsigned release APK is 3,528,630 bytes (SHA256
`84525f49918e34fc3b995b1e1ae2d33e988da1affcfce312b87a35a940fc3e2e`).
The workspace evidence index is
`outputs/ci-9d38bc32f/verification-evidence.json`, outside the repository;
it records the exact head, seven report/log evidence files and their hashes,
both APK paths and hashes, and the overall failure. The detailed files
`verify-reports-evidence.json` and `device-failure-evidence.json` preserve
the successful verification job and the two distinct device-job failures.

Subsequent Home/navigation, settings, account, About and workflow changes in
the working tree are not covered by the 9d38bc32f run. They require a separately
reviewed commit and exact-head Actions results.

The required outcome preserves the original functionality and UX while
replacing Flutter with Kotlin/Compose. Placeholder pages and simplified
navigation, settings, account and player layouts fail that requirement. No
visual comparison or complete interaction parity has been verified.

## SDK and dependency requirements

The Google SDK [repository schema 3](https://dl.google.com/android/repository/repository2-3.xml) publishes `platforms;android-37.2` (stable channel, revision 2, no codename), `build-tools;37.0.0`, and Google APIs x86_64 system images for API 26 and 37.2. The older unqualified `platforms;android-37` string is absent. The workflow now installs the actual packages.

AGP 9.5.3 `CommonExtension` source declares `compileSdkMinor` separately from `compileSdkExtension`. All Android modules compile against major API 37 and minor API 2; the application targets major API 37 and supports API 26 onward. SDK extensions and preview codenames are not used to approximate the missing platform.

31 actual AndroidX AARs were downloaded and their `META-INF/com/android/build/gradle/aar-metadata.properties` inspected. Compose UI/Foundation/Animation/UI tests 1.13.1 require at least major 37, minor 1, extension 0 and AGP 9.1.0. Core 1.20.0, Lifecycle Compose 2.11.1 and Material3 1.5.0 require major 37, minor 0. Activity 1.13.1 and Navigation3 1.2.2 require 36. None declares a preview codename. The available stable 37.2 platform satisfies these metadata requirements; this does not prove source compilation or runtime behavior.

The fixed android-emulator-runner commit preserves the API level as a string when constructing platform and system-image package paths, so the matrix uses `26` and `"37.2"`. Both emulator jobs completed successfully in historical run 50835986618. The later 9d38bc32f run failed for the distinct reasons recorded above.

## Acceptance boundary

A successful workflow establishes compilation, the authored JVM and instrumentation assertions, lint, and APK assembly for that commit. It cannot prove unchanged UX, real account access, all source routes and settings, authenticated mutations, playback under real network conditions, download migration, background/PiP behavior, or performance relative to Flutter. These remain separate acceptance requirements recorded in README.md and NATIVE_STATUS.md.
