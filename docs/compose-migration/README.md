# Android Compose migration

The native Android migration lives in the existing android/ build on
compose/native-android. The original lib/ Flutter implementation remains the
feature baseline at revision 72422c23d816e7d0b227f43f8917b04a1e2c2dd2.

This is a work in progress. The written source and route mappings do not prove
functional parity. In particular, BrowseDataSource.Unavailable is still used:
recommendations, search, dynamics, collections, messages, comments and other
browse pages cannot load their real content. QR login is explicitly disabled.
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

Dependency baseline, verified against official metadata on 2026-12-21:
Compose BOM 2026.12.00, Kotlin 2.5.0, AGP 9.5.3, Gradle 9.8.1, Navigation3
1.2.2, Lifecycle 2.11.1 and Media3 1.11.1. The Android minimum is API 26;
compile SDK is API 37.2 and target SDK is API 37. Compose UI requires at least
API 37.1, verified from its AAR metadata. The platform package is
platforms;android-37.2 and the SDK minor level is configured explicitly.
Gradle 9.8.1 stays within Kotlin 2.5's
documented fully supported range.

The WebDAV settings page connects to a dedicated client for directory checks,
settings backup and restore. It uses the source phone/tablet filenames and
stores the local password with Android Keystore encryption. Backup and restore
retain the local connection by default; including connection credentials is an
explicit option. Server and device behavior still require verification.

Remaining work includes real browse data and mutations; complete account
authentication; all source route behavior; all persisted settings' consumers;
source download import; AV and season-only links;
DRM/PUGV; advanced danmaku; player-integrated casting and SponsorBlock; and
device verification of playback, background sessions, PiP and downloads.
Existing video action and PGC request parameters still need behavior review.
Repeated App query values are signed and transmitted as ordered entries;
all 21 network tests passed in Actions run 50802477837. BV page and initial
timestamp arguments are connected for DASH and progressive streams, including
segment index conversion. Actions run 50821082805 passed all 110 JVM tests,
including 16 start/timeline cases and 12 WebDAV cases; app theme lint failed.
Real MediaController transport, WebDAV servers and device playback remain
unverified. Source mapping reports retain the remaining gaps.

See CI_STATUS.md for actual workflow outcomes. See BASELINE.md, baseline.json,
NATIVE_STATUS.md and native-status.json for
the original route, setting, cache, README feature and HTTP-method inventories.
Run the included Python generators only to update source inventories. Those
scripts neither compile nor execute tests and must not be treated as validation.
