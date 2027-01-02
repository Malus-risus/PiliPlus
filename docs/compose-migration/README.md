# Android Compose migration

The native Android migration lives in the existing android/ build on
compose/native-android. The Flutter implementation on Malus-risus/PiliPlus main is the acceptance
baseline. The current snapshot is 531510cc81f678e9b9344e2b81d0346d12b6a8fa.
Confirm and record the remote SHA before refreshing the inventories; run the
baseline generator against that source snapshot, not the Compose checkout.

Only the framework may change: native screens are written in Kotlin and must
preserve the original functionality, layouts, navigation, interactions and
setting defaults. This is a work in progress. The written source and route
mappings do not prove functional or UX parity. Simplified native screens and
placeholder pages remain unfinished work. BrowseScreen and BrowseSearchScreen
resolve the default data source to BiliBrowseDataSource. LoginScreen includes
QrTab. Check each route and authenticated flow against the Flutter baseline.
No full migration or performance improvement has been verified.

The Android build uses native Compose Material 3, Navigation 3, screen
ViewModels with lifecycle-aware state, Media3 playback, DataStore preferences
and encrypted account storage, and Room for local history. The original three
bottom tabs (home, dynamics, profile) have independent saved navigation stacks.
Settings and account storage load before choosing the initial tab and theme.

All compilation, unit tests, lint, APK builds and instrumentation tests run in
GitHub Actions. Do not run Gradle or Flutter builds on the local machine. The
Compose Android workflow runs on migration branch pushes and pull requests;
the Build workflow is a manual entry point to the same native workflow.
Verification artifacts include a separate installable debug APK
(com.example.piliplus.compose), an unsigned optimized release APK and reports.
The debug package does not share the installed Flutter application's storage.

Dependency baseline, verified against official metadata on 2026-12-22:
Compose BOM 2026.12.00, Kotlin 2.5.0, AGP 9.5.3, Gradle 9.8.1, Navigation3
1.2.2, Lifecycle 2.11.1 and Media3 1.11.2. The Android minimum is API 26;
compile SDK is API 37.2 and target SDK is API 37. Compose UI requires at least
API 37.1, verified from its AAR metadata. The platform package is
platforms;android-37.2 and the SDK minor level is configured explicitly.
Gradle 9.8.1 is retained because Kotlin 2.5.0 fully supports Gradle
8.14-9.8.1; Gradle 9.9.4 is the latest stable release. AGP 9.5.3 exceeds
the published fully supported AGP range of 8.8.2-9.4.1. The successful
74e PR CI is project evidence and does not change that official range.
See the [Kotlin compatibility table](https://kotlinlang.org/docs/gradle-configure-project.html#apply-the-plugin).

The WebDAV settings page connects to a dedicated client for directory checks,
settings backup and restore. It uses the source phone/tablet filenames and
stores the local password with Android Keystore encryption. Backup and restore
retain the local connection by default; including connection credentials is an
explicit option. Server and device behavior still require verification.

Remaining acceptance work includes real browse data and mutations; complete account
authentication; all source route behavior; all persisted settings' consumers;
source download import; season-only link parity;
DRM/PUGV; advanced danmaku; player-integrated casting and SponsorBlock; and
device verification of playback, background sessions, PiP and downloads.
Existing video action and PGC request parameters still need behavior review.
Repeated App query values are signed and transmitted as ordered entries.
BV page and initial timestamp arguments are connected for DASH and progressive
streams, including segment index conversion. See [CI verification evidence](CI_STATUS.md) for the latest
exact-commit build, JVM, lint and device results and [the resume checkpoint](resume-checkpoint.md)
for current integration and outstanding parity checks. Device smoke tests do not
validate production playback or complete UX parity. Original autoplay, navigation,
settings, account and full-screen player UX still need comparison with Flutter.
Real WebDAV servers, authenticated playback, background/PiP and performance
remain unverified. Source mapping reports retain these gaps.

See BASELINE.md, baseline.json,
NATIVE_STATUS.md and native-status.json for
the original route, setting, cache, README feature and HTTP-method inventories.
Run the included Python generators only to update source inventories. Those
scripts neither compile nor execute tests and must not be treated as validation.
