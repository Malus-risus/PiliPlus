# Account migration status

Implemented source paths cover local account/session persistence, four independent
account roles, Cookie login, official WebView login, selecting/removing accounts,
and importing/exporting the original Flutter account JSON shape. Credentials are
stored in an encrypted DataStore payload using Android Keystore AES-GCM.

Account files are read with a 4 MiB byte limit before their complete JSON text is
allocated. An initial credential-read failure prevents ordinary account switching
from overwriting the unread payload; a verified login or nonempty valid import
can recover it. Started account commits finish persistence and public-state
publication together on an IO dispatcher. Logout stops a pending login and binds
the existing logout request to the requested account identity.

QR login is **not implemented**. The UI disables it explicitly. The native
network module has no `BiliLoginRepository`; the previous unresolved references
must not be counted as a working login flow. Authentication coverage therefore
remains incomplete until an authorized, independently verified adapter exists.

The missing QR adapter's source contract is `lib/http/login.dart`:

- `LoginHttp.getHDcode` returns `authCode` and `url`.
- `LoginHttp.codePoll` returns `status`, outer `code`, `data`, and `msg`.
- Successful account data includes `cookie_info.cookies` and `token_info`.
- Each login attempt requires an independent `LoginSession` jar; a successful
  session must be verified before `SessionRepository.completeLogin` persists it.
- `access_token` and `refresh_token`, when available, belong to that account.
- Polling must stop on expiration, navigation away, or ViewModel disposal.

No QR runtime, password/SMS app-token runtime, account migration compatibility,
or on-device Keystore behavior has been claimed verified. Build and test execution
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

There are 27 instrumentation tests: 16 repository/ViewModel tests and 11 Compose
UI tests. They use a real encrypted `SessionRepository`, one temporary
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

Full baseline parity remains incomplete. QR, native password/SMS token login and
its Geetest flow are still absent. `AccountScreen` currently combines account
management with Cookie/official-WebView login instead of the original four-tab
login page. Also, `core:data`'s `completeLogin` automatically assigns the first
account to every role and subsequent accounts to MAIN; the Flutter baseline
persists a login without those automatic assignments and asks for account mode
when MAIN is anonymous. Core selection policy and app/settings route integration
are outside this account-only write scope. These existing gaps are not accepted
as zero-experience-change parity by the added tests.
