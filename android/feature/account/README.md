# Account migration status

Implemented source paths cover local account/session persistence, four independent
account roles, the four-tab login page (password, SMS, QR and Cookie), official
WebView login, selecting/removing accounts, and importing/exporting the original
Flutter account JSON shape. Credentials are stored in an encrypted DataStore
payload using Android Keystore AES-GCM.

Account files are read with a 4 MiB byte limit before their complete JSON text is
allocated. An initial credential-read failure prevents ordinary account switching
from overwriting the unread payload; a verified login or nonempty valid import
can recover it. Started account commits finish persistence and public-state
publication together on an IO dispatcher. Logout stops a pending login and binds
the existing logout request to the requested account identity.

Password and SMS login use the app-token endpoints with salted RSA, risk phone
verification, OAuth token exchange and Geetest WebView. QR login creates and polls
tickets with local/server expiry, saves or copies the login URL, and opens
`bilibili://browser` links in another app. Cookie login verifies an isolated
session before persistence. Each login attempt uses an independent `LoginSession`
jar and requires a verified account identity before `SessionRepository`
persistence. Geetest WebView allows mixed content and keeps the dialog open on
JavaScript or load errors, closing only on success or explicit close. No runtime
or on-device Keystore behavior has been claimed verified; build and test execution
is restricted to GitHub Actions by the user's instruction.

## Account audit and instrumentation coverage

The authoritative comparison is `72422c23d816e7d0b227f43f8917b04a1e2c2dd2`,
including `lib/pages/login/`, `lib/utils/accounts.dart`, `lib/utils/login_utils.dart`
and the logout dialogs in `lib/pages/setting/view.dart`. The native feature keeps
role edits in an uncommitted draft, persists all four roles together, discards
cancelled drafts, and binds each remote logout to that account's own session.
Partial remote failures retain only failed targets; successful targets are
removed from the local repository. The partial-failure dialog remains busy
until that removal commits. Duplicate dialog requests and busy destructive
operations are guarded. Detailed role choices wrap as in the source dialog.
Cookie input survives configuration restoration, clears once for each successful
persisted login, and remains available after network or persistence failure.
Successful login clears an outstanding account action; local logout still closes
its confirmation immediately. A failed local persistence commit is reported
through the existing notice callback after the confirmation has closed.
`LoginRepository` builds `device_id` from 16 random bytes, BCD date/time bytes and
8 random bytes, followed by Flutter's two-hex-digit byte-sum checksum.

There are 39 instrumentation tests: 16 `AccountViewModel` tests, 11 `AccountScreen`
Compose UI tests, and 12 `Login` tests (3 Compose UI and 9
ViewModel/network/device ID checks). They use a real encrypted `SessionRepository`,
one temporary
`PreferenceDataStoreFactory` file per test, and `mockwebserver3.MockWebServer`.
A test transport forwards the real request binding's cookies for the original
trusted HTTPS URL to localhost; cookies and CSRF are not fabricated by a fake
repository. Controlled DataStore writes demonstrate atomic role publication,
prevent duplicate commits, and throw `IOException` to exercise failure paths.
A second repository reads the committed encrypted preferences. `@After` releases
write gates, clears the retained ViewModel store, joins the original coroutine
jobs, closes the transport/server, and removes only the test's canonical temporary
directory. The shared Android Keystore alias is kept intact. The androidTest
manifest enables cleartext traffic for the localhost server.

`StateRestorationTester` verifies saveable Cookie input and dialog state with the
same retained ViewModel store, representing configuration recreation. It does
not establish restoration after process death with a fresh ViewModel store.
The intended device target is `:feature:account:connectedDebugAndroidTest` in
GitHub Actions. No Gradle task, compilation, unit test, lint, APK build, emulator,
or instrumentation test has been run locally; added coverage is not passing
runtime evidence.

Full baseline parity remains incomplete. `AccountScreen` still exposes its own
Cookie/official-WebView login panel in addition to the four-tab `LoginScreen`, and
`core:data`'s `completeLogin` automatically assigns the first account to every
role and subsequent accounts to MAIN; the Flutter baseline persists a login
without those automatic assignments and asks for account mode when MAIN is
anonymous. Core selection policy and app/settings route integration are outside
this account-only write scope. On-device Keystore behavior and runtime execution
of the new login paths remain unverified.
