#!/usr/bin/env python3
"""Describe written native sources separately from unproven feature parity."""
from __future__ import annotations

import json
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
TOOLS = "android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/"
BROWSE = "android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt"
PLAYER = "android/feature/player/src/main/java/com/example/piliplus/feature/player/"
SETTINGS = "android/feature/settings/src/main/java/com/example/piliplus/feature/settings/SettingsScreen.kt"
WEBDAV = "android/feature/settings/src/main/java/com/example/piliplus/feature/settings/WebDavScreen.kt"

# Explicitly register named production BrowseDataSource implementations here.
# Typed constructor parameters and the anonymous Unavailable default are not adapters.
# Registration records source candidates only; parity and CI remain unverified.
BROWSE_DIR = BROWSE.removesuffix("BrowseScreen.kt")
SETTINGS_DIR = SETTINGS.removesuffix("SettingsScreen.kt")
BROWSE_ADAPTER_SOURCES = (BROWSE_DIR + "BiliBrowseDataSource.kt",)


def native_source(route: str) -> str:
    exact = {
        "/": "android/app/src/main/kotlin/com/example/piliplus/MainActivity.kt",
        "/loginPage": "android/feature/account/src/main/java/com/example/piliplus/feature/account/LoginScreen.kt",
        "/videoV": PLAYER + "VideoScreen.kt", "/liveRoom": PLAYER + "LiveRoomScreen.kt",
        "/audio": PLAYER + "AudioScreen.kt",
        "/musicDetail": TOOLS + "MusicScreen.kt",
        "/home": BROWSE_DIR + "BrowseHomeScreen.kt",
        "/memberSearch": BROWSE_DIR + "MemberSearchScreen.kt",
        "/myReply": BROWSE_DIR + "MyReplyScreen.kt",
        "/followSearch": BROWSE_DIR + "FollowSearchScreen.kt",
        "/createFav": BROWSE_DIR + "CreateFavScreen.kt",
        "/fav": BROWSE_DIR + "FavoriteScreen.kt",
        "/favDetail": BROWSE_DIR + "FavoriteFolderScreen.kt",
        "/editProfile": BROWSE_DIR + "EditProfileScreen.kt",
        "/spaceSetting": BROWSE_DIR + "SpaceSettingScreen.kt",
        "/matchInfo": BROWSE_DIR + "MatchInfoScreen.kt",
        "/bubble": BROWSE_DIR + "BubbleScreen.kt",
        "/fansMedal": BROWSE_DIR + "FansMedalScreen.kt",
        "/setting": SETTINGS, "/settingsSearch": SETTINGS_DIR + "SettingsSearchScreen.kt",
        "/colorSetting": SETTINGS_DIR + "ColorSelectScreen.kt",
        "/fontSetting": SETTINGS_DIR + "FontSizeSelectScreen.kt",
        "/displayModeSetting": SETTINGS_DIR + "DisplayModeScreen.kt",
        "/playSpeedSet": SETTINGS_DIR + "PlaySpeedSetScreen.kt",
        "/barSetting": SETTINGS_DIR + "BarSettingScreen.kt",
        "/download": "android/feature/download/src/main/java/com/example/piliplus/feature/download/DownloadScreen.kt",
        "/webview": TOOLS + "BrowserScreen.kt", "/dlna": TOOLS + "DlnaScreen.kt",
        "/sponsorBlock": TOOLS + "SponsorBlockScreen.kt", "/logs": TOOLS + "LogsScreen.kt",
        "/danmakuBlock": TOOLS + "DanmakuRulesScreen.kt", "/liveDmBlockPage": TOOLS + "DanmakuRulesScreen.kt",
        "/webdavSetting": WEBDAV, "/webdav": WEBDAV,
    }
    if route in exact:
        return exact[route]
    if route in {"/favSearch", "/historySearch", "/laterSearch"}:
        return BROWSE_DIR + "LibrarySearchScreen.kt"
    if route in {"/search", "/searchResult", "/searchTrending"}:
        return BROWSE_DIR + "BrowseSearchScreen.kt"
    if route in {"/followed", "/sameFollowing"}:
        return BROWSE_DIR + "FollowRelationExtraScreen.kt"
    if route in {"/upowerRank", "/ssWeb", "/memberGuard"}:
        return BROWSE_DIR + "MemberExtraScreens.kt"
    return BROWSE


def written_tests(directory: Path) -> list[dict]:
    tests = []
    for path in sorted(directory.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        tests.append({"source": path.relative_to(ROOT).as_posix(),
                      "test_methods_written": len(re.findall(r"@Test\b", text)),
                      "execution_status": "See GitHub Actions for the revision"})
    return tests


def main() -> None:
    baseline = json.loads((HERE / "baseline.json").read_text(encoding="utf-8"))
    adapters = [source for source in BROWSE_ADAPTER_SOURCES if (ROOT / source).is_file()]
    records = []
    for entry in baseline["routes"]:
        candidate = native_source(entry["route"])
        path = ROOT / candidate
        exists = path.is_file()
        text = path.read_text(encoding="utf-8") if exists else ""
        record = {"route": entry["route"], "original_sources": entry["page_sources"],
                        "native_entrypoint_candidate": candidate, "source_exists": exists,
                        "implementation_status": "ui_only_adapter_missing" if candidate == BROWSE and not adapters else "source_present_parity_unverified" if exists else "missing",
                        "still_flutter_entrypoint": bool(re.search(r"\b(?:FlutterActivity|FlutterFragmentActivity|AudioServiceActivity)\b|io\.flutter\.", text)),
                        "original_behavior_parity": "unverified", "ux_parity": "unverified", "ci_validation": "unverified", "evidence": []}
        records.append(record)
    native_route_aliases = []
    for route in ("/webdavSetting", "/webdav"):
        candidate = native_source(route)
        path = ROOT / candidate
        exists = path.is_file()
        text = path.read_text(encoding="utf-8") if exists else ""
        native_route_aliases.append({
            "route": route, "canonical_route": "/webdav",
            "mapping_scope": "Native alias for a directly opened source page; outside the named source route baseline.",
            "original_sources": ["lib/pages/webdav/view.dart:13"],
            "source_navigation_sources": ["lib/pages/setting/view.dart:121", "lib/pages/setting/view.dart:140"],
            "native_entrypoint_candidate": candidate, "source_exists": exists,
            "implementation_status": "source_present_parity_unverified" if exists else "missing",
            "still_flutter_entrypoint": bool(re.search(r"\b(?:FlutterActivity|FlutterFragmentActivity|AudioServiceActivity)\b|io\.flutter\.", text)),
            "original_behavior_parity": "unverified", "ux_parity": "unverified", "ci_validation": "unverified", "evidence": [],
        })
    tests = written_tests(ROOT / "android/feature/tools/src/test")
    instrumentation_tests = written_tests(ROOT / "android/app/src/androidTest")
    tool_state_sources = [TOOLS + name for name in ("DlnaViewModel.kt", "SponsorBlockViewModel.kt", "DanmakuRulesViewModel.kt", "ToolLogsViewModel.kt") if (ROOT / (TOOLS + name)).is_file()]
    data = {"schema_version": 2, "source_commit": baseline["source_commit"],
            "evidence_scope": "File existence and manually selected entrypoint candidates only. No compile or runtime evidence. No screenshot or interaction equivalence evidence; source mapping does not establish feature or UX parity.",
            "routes": records, "native_route_aliases": native_route_aliases,
            "tools_tests": tests, "app_instrumentation_tests": instrumentation_tests,
            "tools_state_sources_present": tool_state_sources, "browse_adapter_candidates": adapters}
    (HERE / "native-status.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    lines = ["# Native source mapping and verification status", "",
             "This map separates source work from verified parity. A shared native entrypoint can be a candidate for several source routes; its presence does not prove those routes' original behavior or UX. All behavior parity, UX parity and GitHub Actions validation fields remain **unverified**. No screenshot or actual interaction equivalence evidence is recorded here.", "",
             "Run `python docs/compose-migration/generate_native_status.py` after source edits. This script inspects files and counts written test methods; it does not compile or execute Kotlin.", "",
             "## Route mapping", "", "| Source route | Original page | Native entrypoint candidate | Written source | Parity / CI | UX parity |", "|---|---|---|---|---|---|"]
    for row in records:
        if not row["source_exists"]:
            state = "missing"
        elif row["still_flutter_entrypoint"]:
            state = "still Flutter"
        elif row["implementation_status"] == "ui_only_adapter_missing":
            state = "UI only; adapter missing"
        else:
            state = row.get("implementation_notes", "present; parity unverified")
        lines.append(f"| `{row['route']}` | `{', '.join(row['original_sources'])}` | `{row['native_entrypoint_candidate']}` | {state} | unverified / unverified | {row['ux_parity']} |")
    lines += ["", "## Native WebDAV route aliases", "",
              f"The original WebDAV page is opened directly from `lib/pages/setting/view.dart:121` and `lib/pages/setting/view.dart:140`, outside the {len(records)} named source routes in baseline.json. The following native aliases map that source page to WebDavScreen through AppRoute/MainActivity wiring. Source presence does not prove original behavior parity, UX parity or CI validation.", "",
              "| Native alias | Canonical route | Original page | Native entrypoint candidate | Written source | Parity / CI | UX parity |",
              "|---|---|---|---|---|---|---|"]
    for row in native_route_aliases:
        state = "missing" if not row["source_exists"] else "still Flutter" if row["still_flutter_entrypoint"] else "present; parity unverified"
        lines.append(f"| `{row['route']}` | `{row['canonical_route']}` | `{', '.join(row['original_sources'])}` | `{row['native_entrypoint_candidate']}` | {state} | unverified / unverified | {row['ux_parity']} |")
    lines += ["", "## Current browse gap", "",
              ("Adapter candidates are present: " + ", ".join(adapters) + ". Their presence still requires app wiring, behavior and contract verification." if adapters else "No named production BrowseDataSource implementation was found. BrowseDataSource.kt exposes an Unavailable implementation whose load operation throws, and the module README explicitly records missing real adapters and mutations. BrowseScreen, parsers, view models and their tests are written UI/state work; these routes remain incomplete until real adapters and app wiring are implemented and verified."), "",
              "## Tools source and pending validation", "",
              "| Source feature | Written native sources | Verification still needed |", "|---|---|---|",
              "| WebView, deep links | BrowserScreen.kt, DeepLinkParser.kt | Initial/redirected links, native back behavior, account cookie sync, trusted website functionality, Android WebView lifecycle. Original note-page JS hooks still require dedicated migration and behavior checks. |",
              "| DLNA | DlnaClient.kt, DlnaScreen.kt, DlnaViewModel.kt | Runtime local-network permission, real device discovery, HTTP device descriptions, SetAVTransportURI/Play/Pause/Stop/Seek. A unit test of URL resolution cannot prove casting works. |",
              "| SponsorBlock | SponsorBlockClient.kt, SponsorBlockScreen.kt, SponsorBlockViewModel.kt | Actual server contracts, voting/submission/port-video behavior and player skip/mute integration. Source client/UI alone does not prove playback integration. |",
              "| Video danmaku rules | DanmakuRules.kt, DanmakuRulesScreen.kt, DanmakuRulesViewModel.kt | Authenticated cloud CRUD, persistence, live player consumption and renderer filtering. |",
              "| Live danmaku rules | LiveDanmakuCloudClient.kt, DanmakuRulesScreen.kt, DanmakuRulesViewModel.kt | WBI callback wiring, original keyword/UID endpoints, per-room inputs, player rules update. |",
              "| Logs | ToolLog.kt, LogsScreen.kt, ToolLogsViewModel.kt | Persist/restart, filtering/copy/share/clear and integration with the rest of the app's diagnostics. |", "",
              "The native tools module uses core:data and core:designsystem. The app must inject `cookieHeader`, `webViewCookies` and `wbiQuery = { api.signWbi(it) }`. The app manifest must allow LAN HTTP for DLNA and declare runtime local-network permission for applicable Android versions.", "",
              "Written tool state sources: " + (", ".join(f"`{path}`" for path in tool_state_sources) or "none") + ". The ViewModel move keeps network and persisted rule/log operations out of composables. Screens subscribe with collectAsStateWithLifecycle and dispatch user actions; local-network permission and Android WebView control remain UI responsibilities. This is source work pending CI, not architecture or behavior verification.", "",
              "## Written JVM tests", "", "| Test source | Methods written | Execution |", "|---|---|---|"]
    lines += [f"| `{test['source']}` | {test['test_methods_written']} | See GitHub Actions for the revision |" for test in tests]
    lines += ["", "The Flutter root ignores `test*`; `android/feature/tools/.gitignore` explicitly restores `src/test/**`. Other native modules' test ignore status must also be checked before CI publication.", "",
              "## Written app instrumentation tests", "",
              "RootNavigationTest covers cold start, the original Home/Dynamics/Profile bottom tabs, Profile → Settings → Back, and retention of the selected Dynamics tab across ActivityScenario.recreate(). The assertions use navigation semantics and the settings editor; they do not require network results. This inventory counts written tests. Check the workflow for each revision for execution results.", "",
              "| Test source | Methods written | Execution |", "|---|---|---|"]
    lines += [f"| `{test['source']}` | {test['test_methods_written']} | See GitHub Actions for the revision |" for test in instrumentation_tests]
    lines += ["", "Required UI contract: `root-navigation` appears on the root page, `nav-home`/`nav-dynamics`/`nav-profile` tag the original three selectable NavigationBarItems, and `profile-settings` tags the Profile settings action. Opening settings removes the root navigation; returning restores the selected Profile tab. Messages and favorites remain Profile actions rather than additional bottom tabs.", "",
              "## Settings and HTTP acceptance", "",
              "The baseline contains the persisted setting declarations listed in baseline.json. Catalogue/editor coverage, persistence and native feature consumption are independent requirements. Preserve distinct boxes and the `sliderDuration` symbol whose stored key is `sliderOffset`.", "",
              "Every public HTTP-layer method in baseline.json retains source location and observed endpoint references. Confirm request signing, identity, pagination, mutations and failure behavior through relevant tests and in-app flows before updating validation evidence.", ""]
    (HERE / "NATIVE_STATUS.md").write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print(json.dumps({"routes_mapped": len(records), "missing_entrypoint_candidates": sum(not row["source_exists"] for row in records),
                      "native_route_aliases_mapped": len(native_route_aliases),
                      "tools_test_methods_written": sum(test["test_methods_written"] for test in tests),
                      "app_instrumentation_test_methods_written": sum(test["test_methods_written"] for test in instrumentation_tests),
                      "verification": "unverified"}))


if __name__ == "__main__":
    main()
