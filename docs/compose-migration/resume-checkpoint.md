# Compose migration resume checkpoint

Updated 2026-12-27, China Standard Time. Work continues on `compose/native-android` in `PiliPlusCompose` and [draft PR #1](https://github.com/Malus-risus/PiliPlus/pull/1). The acceptance reference is the latest `Malus-risus/PiliPlus:main`; the current snapshot is [531510cc81f6](https://github.com/Malus-risus/PiliPlus/commit/531510cc81f678e9b9344e2b81d0346d12b6a8fa).

## Main baseline refresh

- The new main is 28 commits ahead of the former Flutter baseline `72422c23d`. No changed path overlaps the existing Compose changes or the current unstaged WIP. Only the remote tracking ref was fetched; the migration branch was not merged, rebased or pushed.
- The regenerated inventory contains 71 routes, 255 persisted settings and 300 public static HTTP-layer methods. Source mappings and written tests are not parity evidence.
- Re-review the player WIP against the new pinned-header, intro/tab layout, fullscreen orientation and scroll-restoration changes. The upstream delta also covers CDN URLs, settings import, default favorites metadata, dynamic detail actions, live chat, danmaku gestures, audio-only and all-part downloads, token refresh and login risk verification. Verify Android applicability and behavior against main before claiming parity.
- GitHub's PR API still reported the former base SHA when checked, although the live main ref had advanced. The draft PR description now records the new acceptance snapshot and the last green run. Recheck the PR base and CI commit when integrating; the earlier run is evidence for its own head only.

## Integration and Actions

- [Run 51972372284](https://github.com/Malus-risus/PiliPlus/actions/runs/51972372284) passed build, JVM tests, lint, and both Android jobs on `c82a7674725d846a7939362c46690cc7d181fc37`. The XML reports show 282 Browse tests and 74 app plus 39 account tests on each of API 26 and 37.2, with no errors, failures or skips. The two title-edit tests cover both the originating search input and standalone results. The corrected LaTeX tests also passed.
- Draft PR #1 head `f6c6e6381452ccf89dca22507aec2ff4baa39194` adds gRPC insertion search and binds picture uploads and comment posting to one account. [Run 51978196007](https://github.com/Malus-risus/PiliPlus/actions/runs/51978196007) passed build, JVM tests, lint, and both API 26 and 37.2 smoke jobs. This run does not cover the unstaged comment editor.
- [Run 51993533636](https://github.com/Malus-risus/PiliPlus/actions/runs/51993533636) on `15bb93e458aaa1c1405a7a1e10ba8c09158ef8c0` passed build, JVM tests and lint. API 26 and 37.2 both stopped at `:app:compileDebugAndroidTestKotlin` before executing tests: `BrowseNavigationTest` lacked the Compose test `onRoot` import. The fix awaits a fresh run.
- Against `531510cc81f6`, the Compose folder editor now defaults to private for new folders and exposes name, intro and cover on default folders. Written JVM and UI coverage awaits Actions. The standalone editor still drops the successful response at the navigation boundary; the library and video picker still use separate creation dialogs. Flutter inserts or applies the returned folder in those callers. These entry points and result handling still need parity work.
- Reviewed draft thumbnail, crop replacement and screenshot paths against the Flutter baseline. Draft cleanup now deletes only native-owned screenshot and crop files when removed, replaced, dismissed or posted. The screenshot instrumentation test checks removal from disk. Crop UI and preview gesture parity still need device checks.

- Folded replies keep the list, fold token and regular cursor on failure. Explicit retry reuses the token; ordinary pagination never unfolds automatically. Bulk threaded loading retries after 300 ms. The JVM regressions are written, not executed.
- The video thread covers the tab pane, not the player or window. The dialogue list opens inside the thread; Back dismisses the dialogue first. The original list stays mounted. Instrumentation cases cover the player pane with a local fixture, Back, header drag and no comment reload. They have not run in Actions. Rotation, fullscreen, IME and exact transitions remain unverified; the optional edge swipe is not wired.
- The UGC player uses DASH dimensions first, then current-part dimensions. The header uses the sub-16:9 layout threshold, separately from the fullscreen orientation threshold (height greater than width). Its collapse offset is retained through fullscreen dimension changes; the playback overlap check uses hundredths of a dp as in Flutter. Written JVM cases cover the height cap, overlap boundary, and offset retention; real playback, rotation and fullscreen transitions still need device verification.

## Parity checks still needed

- Compare the video screen with `lib/pages/video/view.dart` and `lib/pages/video/widgets/video_layout.dart` in both orientations. Check collapsing and pinned video heights, split pane width, tab persistence, danmaku controls, audio ownership, PiP and navigation from an anchored comment.
- Review main, nested, folded and threaded replies against `lib/pages/video/reply` and `reply_reply`. Exercise reply menus, permission checks, deletion, saved images, poster content and link destinations with different accounts.
- The reply editor starts without autofocus per `lib/pages/video/reply_new/view.dart`. Its draft image preview shows the baseline page indicator, including for one image; the device assertion has not run. Compare preview zoom, drag dismissal and system bar behavior, then check keyboard and panel heights, mentions, search grid paging, crop and screenshot sharing. Compare emote tooltips, ambiguous rich text edits and the complete LaTeX corpus. The fallback in `ReplyDraft.edit` may drop metadata when an edit range is ambiguous.
- All 71 routes require evidence for appearance, layout, copy, interaction, navigation, defaults and data. Keep the PR in draft until verified against `BASELINE.md` and `baseline.json`. A route mapping or a passing workflow alone cannot establish parity.

## Verification rules

Keep existing work in place. Check the branch, index, working tree, PR head and exact SHA of each run before resuming. Use source inspection and `git diff --check` locally. Only GitHub Actions may run Gradle, builds, JVM tests, lint, APK generation or devices. Exclude `outputs/`, APKs, credentials, cookies, signing files and local SDK paths from commits.
