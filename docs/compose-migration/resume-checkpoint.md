# Compose migration resume checkpoint

Updated 2026-12-28, China Standard Time. Resume in `PiliPlusCompose` on `compose/native-android` and [draft PR #1](https://github.com/Malus-risus/PiliPlus/pull/1). The latest [main commit](https://github.com/Malus-risus/PiliPlus/commit/531510cc81f678e9b9344e2b81d0346d12b6a8fa) at the remote check was `531510cc81f678e9b9344e2b81d0346d12b6a8fa`. Check `git ls-remote origin refs/heads/main` again before acceptance. If main advances, refresh the snapshot and inventory from that commit and review the affected screens.

## Recovery audit

- Local HEAD, the remote migration branch and draft PR #1 matched `cda3a8f7ef142e5ec2960d210a5c4062f05c4217` with an empty index. The PR's base metadata still showed `72422c23d`. Use the remote main SHA above.
- All 33 indexed source files match the recorded SHA-256 values after applying the Windows checkout's CRLF line endings to the Git blobs. The inventory contains 71 named routes, 255 persisted settings, 156 README features and 300 static HTTP methods. All 71 mapped native paths exist. The two WebDAV aliases are separate. No route has recorded Flutter parity evidence.

## Committed integration and CI

- [Revision e6744c2ba](https://github.com/Malus-risus/PiliPlus/commit/e6744c2ba05454610942be580d7dc80f4a3f3d20) connects the seven favorite tabs, folder order, folder search, follow status changes, notes and collection removal. It also connects course season favorites to MAIN with account-aware playback metadata and adds ordinary live message copying and sender links from realtime and prefetched data.
- [Run 52103828473](https://github.com/Malus-risus/PiliPlus/actions/runs/52103828473) failed to compile the favorite refresh indicator on `e6744c2ba`. Neither emulator job ran.
- [Run 52111572269](https://github.com/Malus-risus/PiliPlus/actions/runs/52111572269) passed on `cda3a8f7ef142e5ec2960d210a5c4062f05c4217`. The build, both APK uploads, all 855 JVM cases across 103 suites, and lint passed (10 reports without Error/Fatal). API 26 and 37.2 each passed 87 app and 39 account tests with no failures, errors or skips. This result predates the live editor and does not establish route-level Flutter parity.

- The audit counted individual XML cases and checked declared totals across 103 JVM suites and 14 app plus 3 account suites on each device. [Push run 52111568606](https://github.com/Malus-risus/PiliPlus/actions/runs/52111568606) for the same SHA was cancelled. Only the completed PR run supplies the results above.

## Live integration

[Revision 8642f41f0](https://github.com/Malus-risus/PiliPlus/commit/8642f41f0a12c9280164139b503fafdd77b17ead) connects live chat, replies, emotes, shielding, reporting, medal selection, like batching and SuperChat history, cards and export. The editor and medal actions use MAIN. Likes use the MAIN UID with the HEARTBEAT session. [Revision baa8d8208](https://github.com/Malus-risus/PiliPlus/commit/baa8d82085f6d7e114d726681336863e29fb4d18) adjusts favorite card text and border metrics.

[PR run 52150923577](https://github.com/Malus-risus/PiliPlus/actions/runs/52150923577) on `8642f41f0a12c9280164139b503fafdd77b17ead` failed in Browse. The uploaded XML contains 893 cases in 107 suites with 7 failures, no errors or skips. Four medal cases reported an illegal JVM method name in `FansMedalScreenKt`, two timed out and the following reply test reported uncaught exceptions from the medal tests. All 48 live player cases passed. Both emulator suites were skipped. The duplicate [push run 52150917956](https://github.com/Malus-risus/PiliPlus/actions/runs/52150917956) was cancelled.

Check live inline emote scrolling, pager gestures, medal controls, signed-in actions and SuperChat export against Flutter. The viewer rankings and private sharing flow are pending integration.

## Earlier integration

- Earlier DLNA revision `3a0c4e6a282eba1070a9c5f9a030bdde44697c9f` uses port 443 for CDN host replacement while retaining the encoded path and signed query. [Run 52094201380](https://github.com/Malus-risus/PiliPlus/actions/runs/52094201380) passed the build and APK jobs, 822 JVM tests (99 suites including both DLNA cases) and lint (10 reports without Error or Fatal). Both API 26 and 37.2 each passed 85 app and 39 account tests. All XML case counts match the declared totals, with no errors, failures or skips. Hardware casting remains unverified.

- Recovery audit: local branch, remote migration branch and draft PR #1 were all at `352ed825b7ab6adaaf04df3a85e0d7ae625153e9`. The index was empty. The remote `main` SHA, Flutter inventories and native mapping all agree. The mapping finds written entrypoint candidates for 71/71 routes; it records no route-level UX acceptance evidence.
- [Run 52086420157](https://github.com/Malus-risus/PiliPlus/actions/runs/52086420157) verified that exact commit: build and APK assembly passed, 820 JVM tests passed (98 report suites), and all 10 lint reports have no Error/Fatal. The downloaded device reports show 85 app and 39 account tests passed on **each** of API 26 and 37.2, with no failures, errors or skips. The single-image draft preview regression passed on both APIs using the exposed thumbnail; this verifies the test interaction, not full Flutter preview parity.
- The remote main commit matches `BASELINE.md` and `baseline.json` with 71 routes, 255 persisted settings, 156 README entries and 300 static HTTP methods. Use the recorded tree for Flutter sources. The PR base metadata can lag behind the remote branch.
- [Run 52010610939](https://github.com/Malus-risus/PiliPlus/actions/runs/52010610939) on `ec5446901` passed the build, 787 JVM tests, lint and API 37.2. The API 26 app suite failed one assertion when a joined emoji was the 20th character in a folder name.
- [Run 52066993788](https://github.com/Malus-risus/PiliPlus/actions/runs/52066993788) tests `1fd30d693c05919204e3dd7a118757cd8c058918`, which uses character boundaries for folder fields. The build, 787 JVM tests, lint and API 37.2 (81 app and 39 account tests) passed. API 26 initially passed 81 app tests, then ADB failed to report the API level before the account suite and the zero-test guard failed. [The API 26 retry](https://github.com/Malus-risus/PiliPlus/actions/runs/52066993788/attempts/2) passed 81 app and 39 account tests. The retry XML confirms the joined-emoji assertion passed, with zero failures, errors or skips in both suites.
- Folder editor results return to the originating account and navigation entry. The library keeps the server count. Video and audio pickers select the new folder and scope selection changes by account, resource and type. PGC uses ep_id when available and PUGV uses id.
- Commit `095053a743bc138e9aaac39d7cf42c190736930d` adds a dedicated `/favDetail` grid and toolbar, owner controls, non-owner collection, reverse pagination, reorder and batch actions, public links and sharing to dynamics. [Run 52071277422](https://github.com/Malus-risus/PiliPlus/actions/runs/52071277422) passed the build, unit tests, lint and API 26 (85 app and 39 account tests). API 37.2 failed at the single-image draft preview visibility assertion. The follow-up run above passed with the exposed-thumbnail tap instead of the center, which can overlap the crop control.

## Checks for the new integration

- Compare ordinary live chat links, original JSON, moderator data, badges, scroll anchoring, TalkBack and malformed message handling. Check signed-in replies, shielding and reports separately. SuperChat is still open.
- For `/fav`, verify all seven tabs, follow filters, initial tab arguments, reselect gestures, paging, folder drag bounds, batch edits and navigation with real accounts. Confirm that failures leave existing selections and folder order intact.
- For PUGV, verify the HEARTBEAT read and MAIN write on different accounts, guest responses, repeated taps, cancellation, playback errors, and both orientations. Check the remaining introduction content against Flutter.

## Parity checks still needed

- Verify picker restoration after process death, cancellation, account changes, sheet gestures, cover cleanup and authenticated requests on devices. An interrupted crop can leave an app-cache file. Check counts after switching episodes or tracks and the separate PUGV controls. Compare the collapsing header, drag positions, pagination, selection, share sheet and delete results on both API levels. Confirm permission checks, publish failures and anonymous visibility checks with controlled accounts.
- Recheck main's 28-commit delta including player layout, CDN behavior, settings import, dynamic actions, live chat, danmaku, audio-only and all-part downloads, token refresh and login risk verification.
- Compare the video screen with `lib/pages/video/view.dart` and `lib/pages/video/widgets/video_layout.dart` in both orientations. Check collapsing and pinned video heights, split pane width, tab persistence, danmaku controls, audio ownership, PiP and navigation from an anchored comment.
- Review main, nested, folded and threaded replies against `lib/pages/video/reply` and `reply_reply`. Exercise reply menus, permission checks, deletion, saved images, poster content and link destinations with different accounts.
- The reply editor starts without autofocus per `lib/pages/video/reply_new/view.dart`. Its draft image preview shows the baseline page indicator, including for one image; check the device assertion against each new head. Compare preview zoom, drag dismissal and system bar behavior, then check keyboard and panel heights, mentions, search grid paging, crop and screenshot sharing. Compare emote tooltips, ambiguous rich text edits and the complete LaTeX corpus. The fallback in `ReplyDraft.edit` may drop metadata when an edit range is ambiguous.
- All 71 routes require evidence for appearance, layout, copy, interaction, navigation, defaults and data. Keep the PR in draft until verified against `BASELINE.md` and `baseline.json`. A route mapping or a passing workflow alone cannot establish parity.

## Verification rules

Keep existing work in place. Check the branch, index, working tree, PR head and exact SHA of each run before resuming. Use source inspection and `git diff --check` locally. Only GitHub Actions may run Gradle, builds, JVM tests, lint, APK generation or devices. Exclude `outputs/`, APKs, credentials, cookies, signing files and local SDK paths from commits.
