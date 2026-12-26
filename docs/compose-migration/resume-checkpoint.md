# Compose migration resume checkpoint

Updated: 2026-12-26 (local environment date; UTC not independently checked)

## Authoritative state

- Goal: active; fixed Flutter baseline: 72422c23d816e7d0b227f43f8917b04a1e2c2dd2.
- Repository: PiliPlusCompose, branch compose/native-android.
- Local HEAD and remote PR head: b3ab5efde8fd721ff3bee429bcf14022b2ed9db3. The two reviewed local commits c1b41a9e4 and b3ab5efde were pushed without staging or including any uncommitted WIP.
- PR #1 is open and draft. GitHub Actions run 51950253555 (`Compose Android`) completed successfully on exact head b3ab5efde: build/unit/lint plus API 26 and API 37.2 smoke jobs. Each emulator log's required-report step confirms 72 app and 39 account instrumentation tests executed. Earlier run 51924893415 on 6b4901e5a is superseded. No Actions result covers uncommitted worktree WIP.
- `gh auth status` was invalid inside the network sandbox but succeeded after the approved escalation; the two commits were pushed by fast-forward from 6b4901e5a. No force push was used.

## Preserved worktree

- Existing uncommitted and untracked WIP remains in place; no reset/restore/cleanup was run. It covers comment screens/data/reply editing/search and player/comment integration. outputs/ is not present in the current worktree listing and must never be committed if it appears.
- Staging area was empty at the last inspection. git diff --check found no whitespace errors; only existing LF-to-CRLF warnings in MyReplyMessage.kt and ReplyDetailItem.kt.
- Local commits: c1b41a9e4 (deep-link explicit anchor precedence, with parser test) and b3ab5efde (move the original custom icon font into shared design system and update callers).

## Current parity work and evidence

- A source audit confirmed Flutter opens the reply composer without autofocus (lib/pages/video/reply_new/view.dart:147; common_publish_page.dart:14-18,64-68). ReplyEditor.kt now starts at a neutral panel state instead of requesting keyboard focus on open. The actual file was reviewed; no local device/runtime test was run.
- BrowseMessageSource.kt now applies intro filtering even when the request carries a fold cursor and uses the reply item's type ahead of route/action types. Tests add fold-cursor filter and conflicting item/action type cases. Main model reviewed the real diff and whitespace check; the new tests still need CI.
- VideoScreen.kt now gates horizontal playback layout on `horizontalScreen && landscape`, adds related/reply/playlist pages only under the corresponding source/settings conditions, and restores portrait intro/reply tabs with the original comment-first settings/deep-link behavior. Flutter evidence: `lib/pages/video/view.dart:140-150,527-560`; playlist is excluded when portrait. Main model reviewed current source and preserved the remaining known risk: Compose pager/player scrolling and runtime layout are not verified against Flutter's ExtendedNestedScrollView. No local build/device test was run.
- Read-only ReplySearchPicker parity audit found differences in clearing/closing/focus, reselect-to-top, pull-to-refresh, loading/pagination feedback, grid sizing, badge/title styling, and long-press preview ratio. A bounded patch now updates only ReplySearchPicker.kt and ReplySearchPickerTest.kt: reselect-to-top, PullToRefreshBox, skeleton, no extra pagination error footer, setting-based max tile width, 2dp main-axis spacing, FeedBadge, ellipsis, and landscape preview. Main model read both files and accepted the static scope/logic; no UI/build/test verification has been run.
- A separate read-only editor audit found further unresolved parity work: text delta/block editing, adaptive panel height, upload permission gating, and formula corpus equivalence. Keep these open; the neutral initial keyboard change does not complete editor parity.

## Validation and next actions

- No local Gradle, compilation, unit tests, lint, APK build, or emulator was run (prohibited). All runtime/build validation must use GitHub Actions on the exact pushed commit, including build/unit/lint and API 26 + API 37.2 device jobs.
- The two old read-only/VideoScreen agents and the replacement ReplySearchPicker agent have completed and were closed. Main model reviewed the replacement agent's actual files; all these changes remain uncommitted WIP.
- Run 51950253555 build/unit/lint and both emulator jobs passed. Both device logs confirm 72 app and 39 account tests executed; the workflow uploaded debug/release APKs and verification/emulator reports. PR progress comment records this result. CI covers only committed head b3ab5efde, not current uncommitted WIP.
- Next: monitor run 51950253555 to completion for the pushed commits, then continue WIP/source-parity review. Do not claim that the uncommitted WIP passed Actions; push it only after review, with outputs/ and secrets excluded.
- Full 71-route functional and visual parity remains incomplete and unverified. Route reachability or one green workflow is not completion evidence.

## Resume update (2026-12-26)

- Reconfirmed local HEAD and PR head are `b3ab5efde8fd721ff3bee429bcf14022b2ed9db3`; PR #1 remains open draft. GitHub Actions run `51950253555` passed build/unit/lint and API 26/37.2 device jobs for that exact commit.
- Updated the PR body’s verification section to identify that passing run and clarify it does not cover uncommitted worktree changes. Full 71-route UX parity remains incomplete.
- Re-reviewed the delegated `ReplyDraft.edit` change and its test. Found a metadata reassociation edge case when identical displayed text exists elsewhere; the original agent was asked to preserve selection-aware matching and add focused regressions within only `ReplyDraft.kt` and `ReplyDraftTest.kt`. The change remains WIP pending re-review and Actions.
- No local build or tests were run. Existing WIP remains unstaged and preserved.


## Resume update (2026-12-26)

- Audited Flutter emote panel against Compose. Confirmed 6dp cell padding was already present; aligned package-tab geometry to Flutter (8dp padding around 24dp icon), settings button horizontal 10dp padding, trailing 60dp tab-strip inset, and bottom system view padding via navigationBarsPadding().
- Flutter uses a target-anchored long-press tooltip with a 70dp image and emote label; Compose still uses an AlertDialog. This interaction parity gap is explicitly open; no local UI build or test was run.
- Reviewed the actual ReplyLatexTest.kt and ReplyDraft.kt/tests. The Latex cases are hand-authored and do not establish full parity against the Flutter parser. ReplyDraft.edit() retains its documented prefix/suffix heuristic for ambiguous interior edits; metadata can be dropped in ambiguous edits. These are unverified limits, not claimed as solved.
- Only static review and git diff --check were used. No local Gradle/build/test/lint/APK/emulator, staging, commit, push, reset, or cleanup was performed. Existing WIP remains preserved; green Actions run 51950253555 covers committed b3ab5efde only.
- Full 71-route parity remains incomplete. Continue source comparison and require Actions on the exact commit before treating any WIP as validated.


## Resume update (2026-12-26)

- Rechecked PR-head Actions through GitHub: run `51950253555` is completed successfully for committed head `b3ab5efde8fd721ff3bee429bcf14022b2ed9db3`; it does not cover worktree WIP.
- ReplyLatex agent reports a focused parser fix for preserving whitespace after a script when following text has no script, with a regression case in `ReplyLatexTest.kt`. Main-model static inspection remains pending; no local tests/builds were run.
- Confirmed horizontal player parity gap from Flutter `lib/pages/video/widgets/video_layout.dart`: at non-fullscreen landscape, Flutter places player plus intro on the left and tabs/body on the right. Current Compose `VideoScreen.kt` keeps the tab pager below the player. This is still unresolved; no layout edit was made in this resume turn.
- Reply editor read-only audit reports uncertain token metadata reassociation for ambiguous edits in `ReplyDraft.kt`; preserve as an open parity risk. Its keyboard-focus conclusion conflicts with an earlier checkpoint/source audit and must be rechecked against the actual Flutter checkout before changing behavior.
- Existing WIP remains preserved and unstaged. `git diff --check` reports no whitespace errors (only line-ending warnings). Full 71-route parity remains incomplete.

## Resume update (2026-12-26)

- Reviewed the emote-tooltip change in `ReplyEmotePanel.kt` and its focused position/parser tests. The popup anchors to the long-pressed cell, chooses above unless space is short, clamps horizontally, and dismisses on outside input. Only static source review and `git diff --check` were performed; Actions has not compiled or run these uncommitted changes.
- Corrected the editor-audit uncertainty against the checked-in Flutter source: `CommonPublishPage.autofocus` defaults true, but the video reply page explicitly passes `autofocus: false` (`lib/pages/video/reply_new/view.dart:147`), so opening that reply composer without auto-keyboard is consistent with the source. The prior checkpoint finding remains; lifecycle focus details were not re-audited.
- Confirmed PR #1 and Actions state separately; the last successful run remains `51950253555` for committed `b3ab5efde`. Current worktree WIP is unstaged and not covered.
- Horizontal landscape player/body placement and ambiguous reply-token metadata remain open parity risks. Full 71-route parity remains incomplete.
