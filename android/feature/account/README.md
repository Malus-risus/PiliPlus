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
