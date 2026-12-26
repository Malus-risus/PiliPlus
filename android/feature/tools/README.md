# Native tools migration audit

Flutter reference: `72422c23d816e7d0b227f43f8917b04a1e2c2dd2`.

## Scoped fixes

- WebView: restore baseline menu, user agents, HTTPS entry, note/live scripts, passport interception, external-link/download prompts, cookies, saved history and short-link route replacement. Use house dialogs and guard API 29/33 darkening.
- DLNA: restore device-list flow and 20-second discovery, cancellation and multicast cleanup, description/control URL parsing, escaped SOAP, fault detection, selection/pause/play order and local-network permission handling. Discovery still inspects at most 32 descriptions per search.
- SponsorBlock: restore category/settings semantics, server segment order, debug/release headers and submission identity, strict numeric parsing and baseline error messages.
- Links/danmaku/HTTP: preserve barSetting, AU/BGM and QR arguments; unpadded UID CRC32; validate cloud mutations/status; preserve an edited rule on failure; retain encoded query values, Brotli, explicit redirects and body-read cancellation.
- Core handoff: replace rather than stack account session interceptors; preserve explicit cookies only on the original host/scheme. Hive validates account IDs, cookies, duplicates and optional fields without overwriting credentials; large integer progress conversion avoids API-31-only calls.

## Validation

All modified/new scoped Kotlin and build files were reviewed statically for imports, types, opt-ins, house dialogs, API-26 safety and existing callers/tests. This is not a compilation or lint result. The scoped diff introduces 75 JVM test cases relative to HEAD (56 authored in this pass), across tools, network and Hive; none were executed locally. Modified/new scoped text is UTF-8 without BOM and LF; the scoped git diff --check and supplemental untracked-file whitespace checks pass.

## Parent/CI handoff

- The app's outer PageFrame still adds a second toolbar around browser/DLNA content; the SponsorBlock app title remains different from Flutter.
- No player DLNA route supplying media URL/title was found; the tools-home discovery entry alone cannot cast media.
- AU playback and BGM details are still app placeholders. Standalone barSetting routing has been added by the parent work.
- Legacy Hive helpers remain read-only and are not wired into runtime migration here.
- Run compilation, JVM tests, lint and Android/WebView/LAN validation in GitHub Actions or the designated device workflow, never locally for this task. Full zero-experience-change parity is not yet claimed.
