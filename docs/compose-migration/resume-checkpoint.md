# Compose migration resume checkpoint

Updated 2026-12-27, China Standard Time. Work continues on `compose/native-android` in `PiliPlusCompose` and [draft PR #1](https://github.com/Malus-risus/PiliPlus/pull/1). GitHub's current `Malus-risus/PiliPlus:main` tip was checked again and remains [531510cc81f6](https://github.com/Malus-risus/PiliPlus/commit/531510cc81f678e9b9344e2b81d0346d12b6a8fa); use that SHA as the current acceptance snapshot until main advances.

## Current integration

- Both the remote Git ref and GitHub branch API confirm the baseline above. It matches BASELINE.md and baseline.json: 71 routes, 255 persisted settings, 156 README entries and 300 static HTTP methods. The PR targets main; do not use an older PR base SHA as the source inventory.
- [Run 51996378399](https://github.com/Malus-risus/PiliPlus/actions/runs/51996378399) passed build, JVM tests, lint and both Android 26 and 37.2 smoke jobs on b1f21c66a1d2b611129704337b1a283cb3f5a52d. It does not verify the following favorites changes. Check the exact new head and its Actions run on PR #1 before accepting them.
- Folder saves return to the account and navigation entry that opened the editor. The library retains the server count; video and audio pickers select the new folder. The saved selection delta is scoped to account, resource ID and type. The editor limits grapheme clusters, crops covers at 16:9, and uses the original image if cropping is canceled.
- The detail page uses info.mid for ownership, with owner editing, public-link sharing and the source sort menu. Player requests distinguish UGC, PGC and AU, support quick removal and folder limits, and restore the picker after creation. PGC episode lookup and playlists prioritize ep_id; PUGV uses id. The sheet has portrait and landscape drag stops. Regression cases are written, not a claim of parity.

## Parity checks still needed

- Verify picker restoration after process death, cancellation, account changes, sheet gestures, cover cleanup and authenticated requests on devices. An interrupted crop can leave an app-cache file. Check counts after switching episodes or tracks and the separate PUGV controls. Complete the favorites grid, ordering, batch actions, non-owner subscription, sharing to dynamics, cleanup and delete-result handling.
- Recheck main's 28-commit delta including player layout, CDN behavior, settings import, dynamic actions, live chat, danmaku, audio-only and all-part downloads, token refresh and login risk verification.
- Compare the video screen with `lib/pages/video/view.dart` and `lib/pages/video/widgets/video_layout.dart` in both orientations. Check collapsing and pinned video heights, split pane width, tab persistence, danmaku controls, audio ownership, PiP and navigation from an anchored comment.
- Review main, nested, folded and threaded replies against `lib/pages/video/reply` and `reply_reply`. Exercise reply menus, permission checks, deletion, saved images, poster content and link destinations with different accounts.
- The reply editor starts without autofocus per `lib/pages/video/reply_new/view.dart`. Its draft image preview shows the baseline page indicator, including for one image; check the device assertion against each new head. Compare preview zoom, drag dismissal and system bar behavior, then check keyboard and panel heights, mentions, search grid paging, crop and screenshot sharing. Compare emote tooltips, ambiguous rich text edits and the complete LaTeX corpus. The fallback in `ReplyDraft.edit` may drop metadata when an edit range is ambiguous.
- All 71 routes require evidence for appearance, layout, copy, interaction, navigation, defaults and data. Keep the PR in draft until verified against `BASELINE.md` and `baseline.json`. A route mapping or a passing workflow alone cannot establish parity.

## Verification rules

Keep existing work in place. Check the branch, index, working tree, PR head and exact SHA of each run before resuming. Use source inspection and `git diff --check` locally. Only GitHub Actions may run Gradle, builds, JVM tests, lint, APK generation or devices. Exclude `outputs/`, APKs, credentials, cookies, signing files and local SDK paths from commits.
