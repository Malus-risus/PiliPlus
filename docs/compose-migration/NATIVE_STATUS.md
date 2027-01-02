# Native source mapping and verification status

This map separates source work from verified parity. A shared native entrypoint can be a candidate for several source routes; its presence does not prove those routes' original behavior or UX. All behavior parity, UX parity and GitHub Actions validation fields remain **unverified**. No screenshot or actual interaction equivalence evidence is recorded here.

Run `python docs/compose-migration/generate_native_status.py` after source edits. This script inspects files and counts written test methods; it does not compile or execute Kotlin.

## Route mapping

| Source route | Original page | Native entrypoint candidate | Written source | Parity / CI | UX parity |
|---|---|---|---|---|---|
| `/` | `lib/pages/main/view.dart:25` | `android/app/src/main/kotlin/com/example/piliplus/MainActivity.kt` | present; parity unverified | unverified / unverified | unverified |
| `/home` | `lib/pages/home/view.dart:15` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseHomeScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/hot` | `lib/pages/hot/view.dart:18` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/videoV` | `lib/pages/video/view.dart:91` | `android/feature/player/src/main/java/com/example/piliplus/feature/player/VideoScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/webview` | `lib/pages/webview/view.dart:31` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/BrowserScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/setting` | `lib/pages/setting/view.dart:34` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/SettingsScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/fav` | `lib/pages/fav/view.dart:16` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FavoriteScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/favDetail` | `lib/pages/fav_detail/view.dart:29` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FavoriteFolderScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/later` | `lib/pages/later/view.dart:20` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/history` | `lib/pages/history/view.dart:22` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/search` | `lib/pages/search/view.dart:23` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/searchResult` | `lib/pages/search_result/view.dart:16` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/dynamics` | `lib/pages/dynamics/view.dart:16` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/dynamicDetail` | `lib/pages/dynamics_detail/view.dart:49` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/follow` | `lib/pages/follow/view.dart:23` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/fan` | `lib/pages/fan/view.dart:13` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/liveRoom` | `lib/pages/live_room/view.dart:68` | `android/feature/player/src/main/java/com/example/piliplus/feature/player/LiveRoomScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/member` | `lib/pages/member/view.dart:55` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/memberSearch` | `lib/pages/member_search/view.dart:10` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MemberSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/blackListPage` | `lib/pages/blacklist/view.dart:37` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/colorSetting` | `lib/pages/setting/pages/color_select.dart:33` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/ColorSelectScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/fontSetting` | `lib/pages/setting/pages/font_setting.dart:19` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/FontSizeSelectScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/displayModeSetting` | `lib/pages/setting/pages/display_mode.dart:15` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/DisplayModeScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/articlePage` | `lib/pages/article/view.dart:50` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/playSpeedSet` | `lib/pages/setting/pages/play_speed_set.dart:16` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/PlaySpeedSetScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/favSearch` | `lib/pages/fav_search/view.dart:14` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/LibrarySearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/historySearch` | `lib/pages/history_search/view.dart:11` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/LibrarySearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/laterSearch` | `lib/pages/later_search/view.dart:15` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/LibrarySearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/followSearch` | `lib/pages/follow_search/view.dart:10` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FollowSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/whisper` | `lib/pages/whisper/view.dart:18` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/whisperDetail` | `lib/pages/whisper_detail/view.dart:38` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/replyMe` | `lib/pages/msg_feed_top/reply_me/view.dart:23` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/atMe` | `lib/pages/msg_feed_top/at_me/view.dart:23` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/likeMe` | `lib/pages/msg_feed_top/like_me/view.dart:25` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/sysMsg` | `lib/pages/msg_feed_top/sys_msg/view.dart:21` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/loginPage` | `lib/pages/login/view.dart:25` | `android/feature/account/src/main/java/com/example/piliplus/feature/account/LoginScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/memberDynamics` | `lib/pages/member_dynamics/view.dart:17` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/logs` | `lib/pages/setting/pages/logs.dart:24` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/LogsScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/subscription` | `lib/pages/subscription/view.dart:13` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/subDetail` | `lib/pages/subscription_detail/view.dart:19` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/danmakuBlock` | `lib/pages/danmaku_block/view.dart:21` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/DanmakuRulesScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/sponsorBlock` | `lib/pages/sponsor_block/view.dart:25` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/SponsorBlockScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/createFav` | `lib/pages/fav_create/view.dart:25` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/CreateFavScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/editProfile` | `lib/pages/member_profile/view.dart:37` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/EditProfileScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/settingsSearch` | `lib/pages/settings_search/view.dart:22` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/SettingsSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/searchTrending` | `lib/pages/search_trending/view.dart:26` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseSearchScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/dynTopic` | `lib/pages/dynamics_topic/view.dart:40` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/articleList` | `lib/pages/article_list/view.dart:21` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/barSetting` | `lib/pages/setting/pages/bar_set.dart:10` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/BarSettingScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/upowerRank` | `lib/pages/member_upower_rank/view.dart:19` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MemberExtraScreens.kt` | present; parity unverified | unverified / unverified | unverified |
| `/spaceSetting` | `lib/pages/space_setting/view.dart:10` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/SpaceSettingScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/dynTopicRcmd` | `lib/pages/dynamics_topic_rcmd/view.dart:13` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/matchInfo` | `lib/pages/match_info/view.dart:17` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MatchInfoScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/msgLikeDetail` | `lib/pages/msg_feed_top/like_detail/view.dart:19` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/liveDmBlockPage` | `lib/pages/live_dm_block/view.dart:16` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/DanmakuRulesScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/createVote` | `lib/pages/dynamics_create_vote/view.dart:21` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/musicDetail` | `lib/pages/music/view.dart:42` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/MusicScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/popularSeries` | `lib/pages/popular_series/view.dart:26` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/popularPrecious` | `lib/pages/popular_precious/view.dart:17` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/audio` | `lib/pages/audio/view.dart:58` | `android/feature/player/src/main/java/com/example/piliplus/feature/player/AudioScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/mainReply` | `lib/pages/main_reply/view.dart:25` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/followed` | `lib/pages/follow_type/followed/view.dart:9` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FollowRelationExtraScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/sameFollowing` | `lib/pages/follow_type/follow_same/view.dart:9` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FollowRelationExtraScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/download` | `lib/pages/download/download/view.dart:28` | `android/feature/download/src/main/java/com/example/piliplus/feature/download/DownloadScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/dlna` | `lib/pages/dlna/view.dart:15` | `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/DlnaScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/myReply` | `lib/pages/my_reply/view.dart:27` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MyReplyScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/videoWeb` | `lib/pages/member_video_web/archive/view.dart:11` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BrowseScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/ssWeb` | `lib/pages/member_video_web/season_series/view.dart:10` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MemberExtraScreens.kt` | present; parity unverified | unverified / unverified | unverified |
| `/memberGuard` | `lib/pages/member_guard/view.dart:17` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/MemberExtraScreens.kt` | present; parity unverified | unverified / unverified | unverified |
| `/bubble` | `lib/pages/bubble/view.dart:21` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BubbleScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/fansMedal` | `lib/pages/fans_medal/view.dart:21` | `android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/FansMedalScreen.kt` | present; parity unverified | unverified / unverified | unverified |

## Native WebDAV route aliases

The original WebDAV page is opened directly from `lib/pages/setting/view.dart:121` and `lib/pages/setting/view.dart:140`, outside the 71 named source routes in baseline.json. The following native aliases map that source page to WebDavScreen through AppRoute/MainActivity wiring. Source presence does not prove original behavior parity, UX parity or CI validation.

| Native alias | Canonical route | Original page | Native entrypoint candidate | Written source | Parity / CI | UX parity |
|---|---|---|---|---|---|---|
| `/webdavSetting` | `/webdav` | `lib/pages/webdav/view.dart:13` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/WebDavScreen.kt` | present; parity unverified | unverified / unverified | unverified |
| `/webdav` | `/webdav` | `lib/pages/webdav/view.dart:13` | `android/feature/settings/src/main/java/com/example/piliplus/feature/settings/WebDavScreen.kt` | present; parity unverified | unverified / unverified | unverified |

## Current browse gap

Adapter candidates are present: android/feature/browse/src/main/kotlin/com/example/piliplus/feature/browse/BiliBrowseDataSource.kt. Their presence still requires app wiring, behavior and contract verification.

## Tools source and pending validation

| Source feature | Written native sources | Verification still needed |
|---|---|---|
| WebView, deep links | BrowserScreen.kt, DeepLinkParser.kt | Initial/redirected links, native back behavior, account cookie sync, trusted website functionality, Android WebView lifecycle. Original note-page JS hooks still require dedicated migration and behavior checks. |
| DLNA | DlnaClient.kt, DlnaScreen.kt, DlnaViewModel.kt | Runtime local-network permission, real device discovery, HTTP device descriptions, SetAVTransportURI/Play/Pause/Stop/Seek. A unit test of URL resolution cannot prove casting works. |
| SponsorBlock | SponsorBlockClient.kt, SponsorBlockScreen.kt, SponsorBlockViewModel.kt | Actual server contracts, voting/submission/port-video behavior and player skip/mute integration. Source client/UI alone does not prove playback integration. |
| Video danmaku rules | DanmakuRules.kt, DanmakuRulesScreen.kt, DanmakuRulesViewModel.kt | Authenticated cloud CRUD, persistence, live player consumption and renderer filtering. |
| Live danmaku rules | LiveDanmakuCloudClient.kt, DanmakuRulesScreen.kt, DanmakuRulesViewModel.kt | WBI callback wiring, original keyword/UID endpoints, per-room inputs, player rules update. |
| Logs | ToolLog.kt, LogsScreen.kt, ToolLogsViewModel.kt | Persist/restart, filtering/copy/share/clear and integration with the rest of the app's diagnostics. |

The native tools module uses core:data and core:designsystem. The app must inject `cookieHeader`, `webViewCookies` and `wbiQuery = { api.signWbi(it) }`. The app manifest must allow LAN HTTP for DLNA and declare runtime local-network permission for applicable Android versions.

Written tool state sources: `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/DlnaViewModel.kt`, `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/SponsorBlockViewModel.kt`, `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/DanmakuRulesViewModel.kt`, `android/feature/tools/src/main/kotlin/com/example/piliplus/feature/tools/ToolLogsViewModel.kt`. The ViewModel move keeps network and persisted rule/log operations out of composables. Screens subscribe with collectAsStateWithLifecycle and dispatch user actions; local-network permission and Android WebView control remain UI responsibilities. This is source work pending CI, not architecture or behavior verification.

## Written JVM tests

| Test source | Methods written | Execution |
|---|---|---|
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/BrowserScreenTest.kt` | 4 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DanmakuCloudClientTest.kt` | 7 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DanmakuRuleFilterTest.kt` | 6 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DeepLinkParserTest.kt` | 36 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DlnaClientTest.kt` | 6 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DlnaControlUrlTest.kt` | 3 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/DlnaMediaUrlTest.kt` | 2 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/MusicAndLogsTest.kt` | 4 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/SponsorBlockClientTest.kt` | 9 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/SponsorBlockConfigTest.kt` | 4 | See GitHub Actions for the revision |
| `android/feature/tools/src/test/kotlin/com/example/piliplus/feature/tools/ToolsHttpTest.kt` | 3 | See GitHub Actions for the revision |

The Flutter root ignores `test*`; `android/feature/tools/.gitignore` explicitly restores `src/test/**`. Other native modules' test ignore status must also be checked before CI publication.

## Written app instrumentation tests

RootNavigationTest covers cold start, the original Home/Dynamics/Profile bottom tabs, Profile → Settings → Back, and retention of the selected Dynamics tab across ActivityScenario.recreate(). The assertions use navigation semantics and the settings editor; they do not require network results. This inventory counts written tests. Check the workflow for each revision for execution results.

| Test source | Methods written | Execution |
|---|---|---|
| `android/app/src/androidTest/kotlin/com/example/piliplus/BrowseNavigationTest.kt` | 18 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/ControllerStartPositionTest.kt` | 1 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/FloatingNavigationShapeTest.kt` | 2 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/HomeMotionTest.kt` | 12 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/HomeNavigationParityTest.kt` | 9 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/LiveDirectoryNavigationTest.kt` | 1 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/LiveRoomInteractionTest.kt` | 3 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/MainReplyScreenTest.kt` | 4 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/MessageShareInteractionTest.kt` | 2 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/MyReplyScreenTest.kt` | 2 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/RootFeedbackHostTest.kt` | 10 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/RootNavigationTest.kt` | 4 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/RouteIntentTest.kt` | 17 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/SavedReplyMigrationTest.kt` | 1 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/SessionDeletionOrderTest.kt` | 3 | See GitHub Actions for the revision |
| `android/app/src/androidTest/kotlin/com/example/piliplus/WebDavRepositorySourceTest.kt` | 3 | See GitHub Actions for the revision |

Required UI contract: `root-navigation` appears on the root page, `nav-home`/`nav-dynamics`/`nav-profile` tag the original three selectable NavigationBarItems, and `profile-settings` tags the Profile settings action. Opening settings removes the root navigation; returning restores the selected Profile tab. Messages and favorites remain Profile actions rather than additional bottom tabs.

## Settings and HTTP acceptance

The baseline contains the persisted setting declarations listed in baseline.json. Catalogue/editor coverage, persistence and native feature consumption are independent requirements. Preserve distinct boxes and the `sliderDuration` symbol whose stored key is `sliderOffset`.

Every public HTTP-layer method in baseline.json retains source location and observed endpoint references. Confirm request signing, identity, pagination, mutations and failure behavior through relevant tests and in-app flows before updating validation evidence.
