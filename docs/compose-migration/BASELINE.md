# Android Compose migration source baseline

This is a source inventory and acceptance matrix, not a completion report. All native implementation and verification statuses start as `unverified`. Source checkboxes describe the old app only.

Source commit: `531510cc81f678e9b9344e2b81d0346d12b6a8fa`. Target scope: native Android only; compilation and tests run only in GitHub Actions.

Inventoried: **71 registered routes**, **255 persisted setting declarations**, **156 README checklist entries**, **300 public static HTTP-layer methods**.

Also inventoried: **5 local-cache keys** and **9 typed instance/top-level HTTP support methods**. These are separate from application settings and static domain APIs.

`baseline.json` retains source line numbers, page definitions, setting references, method signatures, acceptance criteria and empty evidence fields. `generate_baseline.py` regenerates these files without compiling the app. Do not overwrite recorded future validation with a fresh unverified inventory; keep validation evidence in a separate report.

## Registered routes

| Route | Original page/source | Native module target | Verification |
|---|---|---|---|
| `/` | `MainApp` — `lib/pages/main/view.dart:25` | `android/app` | unverified |
| `/home` | `HomePage` — `lib/pages/home/view.dart:15` | `android/feature/browse` | unverified |
| `/hot` | `HotPage` — `lib/pages/hot/view.dart:18` | `android/feature/browse` | unverified |
| `/videoV` | `VideoDetailPageV` — `lib/pages/video/view.dart:91` | `android/feature/player` | unverified |
| `/webview` | `WebviewPage` — `lib/pages/webview/view.dart:31` | `android/feature/tools` | unverified |
| `/setting` | `SettingPage` — `lib/pages/setting/view.dart:34` | `android/feature/settings` | unverified |
| `/fav` | `FavPage` — `lib/pages/fav/view.dart:16` | `android/feature/browse` | unverified |
| `/favDetail` | `FavDetailPage` — `lib/pages/fav_detail/view.dart:29` | `android/feature/browse` | unverified |
| `/later` | `LaterPage` — `lib/pages/later/view.dart:20` | `android/feature/browse` | unverified |
| `/history` | `HistoryPage` — `lib/pages/history/view.dart:22` | `android/feature/browse` | unverified |
| `/search` | `SearchPage` — `lib/pages/search/view.dart:23` | `android/feature/browse` | unverified |
| `/searchResult` | `SearchResultPage` — `lib/pages/search_result/view.dart:16` | `android/feature/browse` | unverified |
| `/dynamics` | `DynamicsPage` — `lib/pages/dynamics/view.dart:16` | `android/feature/browse` | unverified |
| `/dynamicDetail` | `DynamicDetailPage` — `lib/pages/dynamics_detail/view.dart:49` | `android/feature/browse` | unverified |
| `/follow` | `FollowPage` — `lib/pages/follow/view.dart:23` | `android/feature/browse` | unverified |
| `/fan` | `FansPage` — `lib/pages/fan/view.dart:13` | `android/feature/browse` | unverified |
| `/liveRoom` | `LiveRoomPage` — `lib/pages/live_room/view.dart:68` | `android/feature/player` | unverified |
| `/member` | `MemberPage` — `lib/pages/member/view.dart:55` | `android/feature/browse` | unverified |
| `/memberSearch` | `MemberSearchPage` — `lib/pages/member_search/view.dart:10` | `android/feature/browse` | unverified |
| `/blackListPage` | `BlackListPage` — `lib/pages/blacklist/view.dart:37` | `android/feature/browse` | unverified |
| `/colorSetting` | `ColorSelectPage` — `lib/pages/setting/pages/color_select.dart:33` | `android/feature/settings` | unverified |
| `/fontSetting` | `FontSettingPage` — `lib/pages/setting/pages/font_setting.dart:19` | `android/feature/settings` | unverified |
| `/displayModeSetting` | `SetDisplayMode` — `lib/pages/setting/pages/display_mode.dart:15` | `android/feature/settings` | unverified |
| `/articlePage` | `ArticlePage` — `lib/pages/article/view.dart:50` | `android/feature/browse` | unverified |
| `/playSpeedSet` | `PlaySpeedPage` — `lib/pages/setting/pages/play_speed_set.dart:16` | `android/feature/settings` | unverified |
| `/favSearch` | `FavSearchPage` — `lib/pages/fav_search/view.dart:14` | `android/feature/browse` | unverified |
| `/historySearch` | `HistorySearchPage` — `lib/pages/history_search/view.dart:11` | `android/feature/browse` | unverified |
| `/laterSearch` | `LaterSearchPage` — `lib/pages/later_search/view.dart:15` | `android/feature/browse` | unverified |
| `/followSearch` | `FollowSearchPage` — `lib/pages/follow_search/view.dart:10` | `android/feature/browse` | unverified |
| `/whisper` | `WhisperPage` — `lib/pages/whisper/view.dart:18` | `android/feature/browse` | unverified |
| `/whisperDetail` | `WhisperDetailPage` — `lib/pages/whisper_detail/view.dart:38` | `android/feature/browse` | unverified |
| `/replyMe` | `ReplyMePage` — `lib/pages/msg_feed_top/reply_me/view.dart:23` | `android/feature/browse` | unverified |
| `/atMe` | `AtMePage` — `lib/pages/msg_feed_top/at_me/view.dart:23` | `android/feature/browse` | unverified |
| `/likeMe` | `LikeMePage` — `lib/pages/msg_feed_top/like_me/view.dart:25` | `android/feature/browse` | unverified |
| `/sysMsg` | `SysMsgPage` — `lib/pages/msg_feed_top/sys_msg/view.dart:21` | `android/feature/browse` | unverified |
| `/loginPage` | `LoginPage` — `lib/pages/login/view.dart:25` | `android/feature/account` | unverified |
| `/memberDynamics` | `MemberDynamicsPage` — `lib/pages/member_dynamics/view.dart:17` | `android/feature/browse` | unverified |
| `/logs` | `LogsPage` — `lib/pages/setting/pages/logs.dart:24` | `android/feature/tools` | unverified |
| `/subscription` | `SubPage` — `lib/pages/subscription/view.dart:13` | `android/feature/browse` | unverified |
| `/subDetail` | `SubDetailPage` — `lib/pages/subscription_detail/view.dart:19` | `android/feature/browse` | unverified |
| `/danmakuBlock` | `DanmakuBlockPage` — `lib/pages/danmaku_block/view.dart:21` | `android/feature/tools` | unverified |
| `/sponsorBlock` | `SponsorBlockPage` — `lib/pages/sponsor_block/view.dart:25` | `android/feature/tools` | unverified |
| `/createFav` | `CreateFavPage` — `lib/pages/fav_create/view.dart:25` | `android/feature/browse` | unverified |
| `/editProfile` | `EditProfilePage` — `lib/pages/member_profile/view.dart:37` | `android/feature/browse` | unverified |
| `/settingsSearch` | `SettingsSearchPage` — `lib/pages/settings_search/view.dart:22` | `android/feature/settings` | unverified |
| `/searchTrending` | `SearchTrendingPage` — `lib/pages/search_trending/view.dart:26` | `android/feature/browse` | unverified |
| `/dynTopic` | `DynTopicPage` — `lib/pages/dynamics_topic/view.dart:40` | `android/feature/browse` | unverified |
| `/articleList` | `ArticleListPage` — `lib/pages/article_list/view.dart:21` | `android/feature/browse` | unverified |
| `/barSetting` | `BarSetPage` — `lib/pages/setting/pages/bar_set.dart:10` | `android/feature/settings` | unverified |
| `/upowerRank` | `UpowerRankPage` — `lib/pages/member_upower_rank/view.dart:19` | `android/feature/browse` | unverified |
| `/spaceSetting` | `SpaceSettingPage` — `lib/pages/space_setting/view.dart:10` | `android/feature/browse` | unverified |
| `/dynTopicRcmd` | `DynTopicRcmdPage` — `lib/pages/dynamics_topic_rcmd/view.dart:13` | `android/feature/browse` | unverified |
| `/matchInfo` | `MatchInfoPage` — `lib/pages/match_info/view.dart:17` | `android/feature/browse` | unverified |
| `/msgLikeDetail` | `LikeDetailPage` — `lib/pages/msg_feed_top/like_detail/view.dart:19` | `android/feature/browse` | unverified |
| `/liveDmBlockPage` | `LiveDmBlockPage` — `lib/pages/live_dm_block/view.dart:16` | `android/feature/tools` | unverified |
| `/createVote` | `CreateVotePage` — `lib/pages/dynamics_create_vote/view.dart:21` | `android/feature/browse` | unverified |
| `/musicDetail` | `MusicDetailPage` — `lib/pages/music/view.dart:42` | `android/feature/player` | unverified |
| `/popularSeries` | `PopularSeriesPage` — `lib/pages/popular_series/view.dart:26` | `android/feature/browse` | unverified |
| `/popularPrecious` | `PopularPreciousPage` — `lib/pages/popular_precious/view.dart:17` | `android/feature/browse` | unverified |
| `/audio` | `AudioPage` — `lib/pages/audio/view.dart:58` | `android/feature/player` | unverified |
| `/mainReply` | `MainReplyPage` — `lib/pages/main_reply/view.dart:25` | `android/feature/browse` | unverified |
| `/followed` | `FollowedPage` — `lib/pages/follow_type/followed/view.dart:9` | `android/feature/browse` | unverified |
| `/sameFollowing` | `FollowSamePage` — `lib/pages/follow_type/follow_same/view.dart:9` | `android/feature/browse` | unverified |
| `/download` | `DownloadPage` — `lib/pages/download/download/view.dart:28` | `android/feature/download` | unverified |
| `/dlna` | `DLNAPage` — `lib/pages/dlna/view.dart:15` | `android/feature/tools` | unverified |
| `/myReply` | `MyReply` — `lib/pages/my_reply/view.dart:27` | `android/feature/browse` | unverified |
| `/videoWeb` | `MemberVideoWeb` — `lib/pages/member_video_web/archive/view.dart:11` | `android/feature/browse` | unverified |
| `/ssWeb` | `MemberSSWeb` — `lib/pages/member_video_web/season_series/view.dart:10` | `android/feature/browse` | unverified |
| `/memberGuard` | `MemberGuard` — `lib/pages/member_guard/view.dart:17` | `android/feature/browse` | unverified |
| `/bubble` | `BubblePage` — `lib/pages/bubble/view.dart:21` | `android/feature/browse` | unverified |
| `/fansMedal` | `FansMedalPage` — `lib/pages/fans_medal/view.dart:21` | `android/feature/browse` | unverified |

## Persisted settings

A persisted key appearing in native source does not prove that its feature consumes it. Each key requires type/default/range, restart persistence and observable feature behavior checks.

| Symbol | Stored key | Source | Verification |
|---|---|---|---|
| `SettingBoxKey.btmProgressBehavior` | `btmProgressBehavior` | `lib/utils/storage_key.dart:4` | unverified |
| `SettingBoxKey.defaultVideoQa` | `defaultVideoQa` | `lib/utils/storage_key.dart:5` | unverified |
| `SettingBoxKey.defaultVideoQaCellular` | `defaultVideoQaCellular` | `lib/utils/storage_key.dart:6` | unverified |
| `SettingBoxKey.defaultAudioQa` | `defaultAudioQa` | `lib/utils/storage_key.dart:7` | unverified |
| `SettingBoxKey.defaultAudioQaCellular` | `defaultAudioQaCellular` | `lib/utils/storage_key.dart:8` | unverified |
| `SettingBoxKey.autoPlayEnable` | `autoPlayEnable` | `lib/utils/storage_key.dart:9` | unverified |
| `SettingBoxKey.fullScreenMode` | `fullScreenMode` | `lib/utils/storage_key.dart:10` | unverified |
| `SettingBoxKey.preferCodecs` | `preferCodecs` | `lib/utils/storage_key.dart:11` | unverified |
| `SettingBoxKey.preferCodecsCellular` | `preferCodecsCellular` | `lib/utils/storage_key.dart:12` | unverified |
| `SettingBoxKey.defaultToastOp` | `defaultToastOp` | `lib/utils/storage_key.dart:13` | unverified |
| `SettingBoxKey.defaultPicQa` | `defaultPicQa` | `lib/utils/storage_key.dart:14` | unverified |
| `SettingBoxKey.enableHA` | `enableHA` | `lib/utils/storage_key.dart:15` | unverified |
| `SettingBoxKey.audioOutput` | `audioOutput` | `lib/utils/storage_key.dart:16` | unverified |
| `SettingBoxKey.bufferSize` | `bufferSize` | `lib/utils/storage_key.dart:17` | unverified |
| `SettingBoxKey.bufferSec` | `bufferSec` | `lib/utils/storage_key.dart:18` | unverified |
| `SettingBoxKey.liveBufferSize` | `liveBufferSize` | `lib/utils/storage_key.dart:19` | unverified |
| `SettingBoxKey.liveBufferSec` | `liveBufferSec` | `lib/utils/storage_key.dart:20` | unverified |
| `SettingBoxKey.hardwareDecoding` | `hardwareDecoding` | `lib/utils/storage_key.dart:21` | unverified |
| `SettingBoxKey.videoSync` | `videoSync` | `lib/utils/storage_key.dart:22` | unverified |
| `SettingBoxKey.autosync` | `autosync` | `lib/utils/storage_key.dart:23` | unverified |
| `SettingBoxKey.p1080` | `p1080` | `lib/utils/storage_key.dart:24` | unverified |
| `SettingBoxKey.enableAutoEnter` | `enableAutoEnter` | `lib/utils/storage_key.dart:25` | unverified |
| `SettingBoxKey.enableAutoExit` | `enableAutoExit` | `lib/utils/storage_key.dart:26` | unverified |
| `SettingBoxKey.enableOnlineTotal` | `enableOnlineTotal` | `lib/utils/storage_key.dart:27` | unverified |
| `SettingBoxKey.keyboardControl` | `keyboardControl` | `lib/utils/storage_key.dart:28` | unverified |
| `SettingBoxKey.pauseOnMinimize` | `pauseOnMinimize` | `lib/utils/storage_key.dart:29` | unverified |
| `SettingBoxKey.pgcSkipType` | `pgcSkipType` | `lib/utils/storage_key.dart:30` | unverified |
| `SettingBoxKey.audioPlayMode` | `audioPlayMode` | `lib/utils/storage_key.dart:31` | unverified |
| `SettingBoxKey.showBatteryLevel` | `showBatteryLevel` | `lib/utils/storage_key.dart:32` | unverified |
| `SettingBoxKey.playerVolume` | `playerVolume` | `lib/utils/storage_key.dart:33` | unverified |
| `SettingBoxKey.maxVolume` | `maxVolume` | `lib/utils/storage_key.dart:34` | unverified |
| `SettingBoxKey.enableVerticalExpand` | `enableVerticalExpand` | `lib/utils/storage_key.dart:36` | unverified |
| `SettingBoxKey.feedBackEnable` | `feedBackEnable` | `lib/utils/storage_key.dart:37` | unverified |
| `SettingBoxKey.enableLongShowControl` | `enableLongShowControl` | `lib/utils/storage_key.dart:38` | unverified |
| `SettingBoxKey.horizontalScreen` | `horizontalScreen` | `lib/utils/storage_key.dart:39` | unverified |
| `SettingBoxKey.CDNService` | `CDNService` | `lib/utils/storage_key.dart:40` | unverified |
| `SettingBoxKey.disableAudioCDN` | `disableAudioCDN` | `lib/utils/storage_key.dart:41` | unverified |
| `SettingBoxKey.autoPiP` | `autoPiP` | `lib/utils/storage_key.dart:42` | unverified |
| `SettingBoxKey.enableAutoLongPressSpeed` | `enableAutoLongPressSpeed` | `lib/utils/storage_key.dart:43` | unverified |
| `SettingBoxKey.useRelativeSlide` | `useRelativeSlide` | `lib/utils/storage_key.dart:44` | unverified |
| `SettingBoxKey.sliderDuration` | `sliderOffset` | `lib/utils/storage_key.dart:45` | unverified |
| `SettingBoxKey.enableQuickDouble` | `enableQuickDouble` | `lib/utils/storage_key.dart:46` | unverified |
| `SettingBoxKey.fullScreenGestureReverse` | `fullScreenGestureReverse` | `lib/utils/storage_key.dart:47` | unverified |
| `SettingBoxKey.enableBackgroundPlay` | `enableBackgroundPlay` | `lib/utils/storage_key.dart:48` | unverified |
| `SettingBoxKey.continuePlayInBackground` | `continuePlayInBackground` | `lib/utils/storage_key.dart:49` | unverified |
| `SettingBoxKey.appRcmd` | `appRcmd` | `lib/utils/storage_key.dart:50` | unverified |
| `SettingBoxKey.rcmdSource` | `rcmdSource` | `lib/utils/storage_key.dart:51` | unverified |
| `SettingBoxKey.enableSaveLastData` | `enableSaveLastData` | `lib/utils/storage_key.dart:52` | unverified |
| `SettingBoxKey.minDurationForRcmd` | `minDurationForRcmd` | `lib/utils/storage_key.dart:53` | unverified |
| `SettingBoxKey.minPlayForRcmd` | `minPlayForRcmd` | `lib/utils/storage_key.dart:54` | unverified |
| `SettingBoxKey.minLikeRatioForRecommend` | `minLikeRatioForRecommend` | `lib/utils/storage_key.dart:55` | unverified |
| `SettingBoxKey.exemptFilterForFollowed` | `exemptFilterForFollowed` | `lib/utils/storage_key.dart:56` | unverified |
| `SettingBoxKey.banWordForRecommend` | `banWordForRecommend` | `lib/utils/storage_key.dart:57` | unverified |
| `SettingBoxKey.applyFilterToRelatedVideos` | `applyFilterToRelatedVideos` | `lib/utils/storage_key.dart:58` | unverified |
| `SettingBoxKey.autoUpdate` | `autoUpdate` | `lib/utils/storage_key.dart:59` | unverified |
| `SettingBoxKey.maxCacheSize` | `maxCacheSize` | `lib/utils/storage_key.dart:60` | unverified |
| `SettingBoxKey.defaultShowComment` | `defaultShowComment` | `lib/utils/storage_key.dart:61` | unverified |
| `SettingBoxKey.replySortType` | `replySortType` | `lib/utils/storage_key.dart:62` | unverified |
| `SettingBoxKey.reply2SortType` | `reply2SortType` | `lib/utils/storage_key.dart:63` | unverified |
| `SettingBoxKey.defaultDynamicType` | `defaultDynamicType` | `lib/utils/storage_key.dart:64` | unverified |
| `SettingBoxKey.showDynInteraction` | `showDynInteraction` | `lib/utils/storage_key.dart:65` | unverified |
| `SettingBoxKey.enableHotKey` | `enableHotKey` | `lib/utils/storage_key.dart:66` | unverified |
| `SettingBoxKey.enableSearchRcmd` | `enableSearchRcmd` | `lib/utils/storage_key.dart:67` | unverified |
| `SettingBoxKey.enableQuickFav` | `enableQuickFav` | `lib/utils/storage_key.dart:68` | unverified |
| `SettingBoxKey.enableWordRe` | `enableWordRe` | `lib/utils/storage_key.dart:69` | unverified |
| `SettingBoxKey.enableSearchWord` | `enableSearchWord` | `lib/utils/storage_key.dart:70` | unverified |
| `SettingBoxKey.enableSystemProxy` | `enableSystemProxy` | `lib/utils/storage_key.dart:71` | unverified |
| `SettingBoxKey.enableAi` | `enableAi` | `lib/utils/storage_key.dart:72` | unverified |
| `SettingBoxKey.disableLikeMsg` | `disableLikeMsg` | `lib/utils/storage_key.dart:73` | unverified |
| `SettingBoxKey.defaultHomePage` | `defaultHomePage` | `lib/utils/storage_key.dart:74` | unverified |
| `SettingBoxKey.previewQuality` | `previewQuality` | `lib/utils/storage_key.dart:75` | unverified |
| `SettingBoxKey.checkDynamic` | `checkDynamic` | `lib/utils/storage_key.dart:76` | unverified |
| `SettingBoxKey.dynamicPeriod` | `dynamicPeriod` | `lib/utils/storage_key.dart:77` | unverified |
| `SettingBoxKey.schemeVariant` | `schemeVariant` | `lib/utils/storage_key.dart:78` | unverified |
| `SettingBoxKey.showViewPoints` | `showViewPoints` | `lib/utils/storage_key.dart:79` | unverified |
| `SettingBoxKey.showRelatedVideo` | `showRelatedVideo` | `lib/utils/storage_key.dart:80` | unverified |
| `SettingBoxKey.showVideoReply` | `showVideoReply` | `lib/utils/storage_key.dart:81` | unverified |
| `SettingBoxKey.showBangumiReply` | `showBangumiReply` | `lib/utils/storage_key.dart:82` | unverified |
| `SettingBoxKey.alwaysExpandIntroPanel` | `alwaysExapndIntroPanel` | `lib/utils/storage_key.dart:83` | unverified |
| `SettingBoxKey.expandIntroPanelH` | `exapndIntroPanelH` | `lib/utils/storage_key.dart:84` | unverified |
| `SettingBoxKey.horizontalSeasonPanel` | `horizontalSeasonPanel` | `lib/utils/storage_key.dart:85` | unverified |
| `SettingBoxKey.horizontalMemberPage` | `horizontalMemberPage` | `lib/utils/storage_key.dart:86` | unverified |
| `SettingBoxKey.replyLengthLimit` | `replyLengthLimit` | `lib/utils/storage_key.dart:87` | unverified |
| `SettingBoxKey.showArgueMsg` | `showArgueMsg` | `lib/utils/storage_key.dart:88` | unverified |
| `SettingBoxKey.reverseFromFirst` | `reverseFromFirst` | `lib/utils/storage_key.dart:89` | unverified |
| `SettingBoxKey.badCertificateCallback` | `badCertificateCallback` | `lib/utils/storage_key.dart:90` | unverified |
| `SettingBoxKey.continuePlayingPart` | `continuePlayingPart` | `lib/utils/storage_key.dart:91` | unverified |
| `SettingBoxKey.cdnSpeedTest` | `cdnSpeedTest` | `lib/utils/storage_key.dart:92` | unverified |
| `SettingBoxKey.horizontalPreview` | `horizontalPreview` | `lib/utils/storage_key.dart:93` | unverified |
| `SettingBoxKey.banWordForReply` | `banWordForReply` | `lib/utils/storage_key.dart:94` | unverified |
| `SettingBoxKey.banWordForZone` | `banWordForZone` | `lib/utils/storage_key.dart:95` | unverified |
| `SettingBoxKey.savedRcmdTip` | `savedRcmdTip` | `lib/utils/storage_key.dart:96` | unverified |
| `SettingBoxKey.openInBrowser` | `openInBrowser` | `lib/utils/storage_key.dart:97` | unverified |
| `SettingBoxKey.refreshDisplacement` | `refreshDisplacement` | `lib/utils/storage_key.dart:98` | unverified |
| `SettingBoxKey.showHotRcmd` | `showHotRcmd` | `lib/utils/storage_key.dart:99` | unverified |
| `SettingBoxKey.audioNormalization` | `audioNormalization` | `lib/utils/storage_key.dart:100` | unverified |
| `SettingBoxKey.fallbackNormalization` | `fallbackNormalization` | `lib/utils/storage_key.dart:101` | unverified |
| `SettingBoxKey.superResolutionType` | `superResolutionType` | `lib/utils/storage_key.dart:102` | unverified |
| `SettingBoxKey.preInitPlayer` | `preInitPlayer` | `lib/utils/storage_key.dart:103` | unverified |
| `SettingBoxKey.mainTabBarView` | `mainTabBarView` | `lib/utils/storage_key.dart:104` | unverified |
| `SettingBoxKey.searchSuggestion` | `searchSuggestion` | `lib/utils/storage_key.dart:105` | unverified |
| `SettingBoxKey.showDecorate` | `showDynDecorate` | `lib/utils/storage_key.dart:106` | unverified |
| `SettingBoxKey.showMedal` | `showMedal` | `lib/utils/storage_key.dart:107` | unverified |
| `SettingBoxKey.enableLivePhoto` | `enableLivePhoto` | `lib/utils/storage_key.dart:108` | unverified |
| `SettingBoxKey.showSeekPreview` | `showSeekPreview` | `lib/utils/storage_key.dart:109` | unverified |
| `SettingBoxKey.showDmChart` | `showDmChart` | `lib/utils/storage_key.dart:110` | unverified |
| `SettingBoxKey.enableCommAntifraud` | `enableCommAntifraud` | `lib/utils/storage_key.dart:111` | unverified |
| `SettingBoxKey.biliSendCommAntifraud` | `biliSendCommAntifraud` | `lib/utils/storage_key.dart:112` | unverified |
| `SettingBoxKey.enableCreateDynAntifraud` | `enableCreateDynAntifraud` | `lib/utils/storage_key.dart:113` | unverified |
| `SettingBoxKey.coinWithLike` | `coinWithLike` | `lib/utils/storage_key.dart:114` | unverified |
| `SettingBoxKey.isPureBlackTheme` | `isPureBlackTheme` | `lib/utils/storage_key.dart:115` | unverified |
| `SettingBoxKey.antiGoodsDyn` | `antiGoodsDyn` | `lib/utils/storage_key.dart:116` | unverified |
| `SettingBoxKey.antiGoodsReply` | `antiGoodsReply` | `lib/utils/storage_key.dart:117` | unverified |
| `SettingBoxKey.expandDynLivePanel` | `expandDynLivePanel` | `lib/utils/storage_key.dart:118` | unverified |
| `SettingBoxKey.springDescription` | `springDescription` | `lib/utils/storage_key.dart:119` | unverified |
| `SettingBoxKey.enableHttp2` | `enableHttp2` | `lib/utils/storage_key.dart:120` | unverified |
| `SettingBoxKey.slideDismissReplyPage` | `slideDismissReplyPage` | `lib/utils/storage_key.dart:121` | unverified |
| `SettingBoxKey.showFSActionItem` | `showFSActionItem` | `lib/utils/storage_key.dart:122` | unverified |
| `SettingBoxKey.enableShrinkVideoSize` | `enableShrinkVideoSize` | `lib/utils/storage_key.dart:123` | unverified |
| `SettingBoxKey.showDynActionBar` | `showDynActionBar` | `lib/utils/storage_key.dart:124` | unverified |
| `SettingBoxKey.darkVideoPage` | `darkVideoPage` | `lib/utils/storage_key.dart:125` | unverified |
| `SettingBoxKey.enableSlideVolumeBrightness` | `enableSlideVolumeBrightness` | `lib/utils/storage_key.dart:126` | unverified |
| `SettingBoxKey.enableScrollVolume` | `enableScrollVolume` | `lib/utils/storage_key.dart:127` | unverified |
| `SettingBoxKey.enableSlideFS` | `enableSlideFS` | `lib/utils/storage_key.dart:128` | unverified |
| `SettingBoxKey.retryCount` | `retryCount` | `lib/utils/storage_key.dart:129` | unverified |
| `SettingBoxKey.retryDelay` | `retryDelay` | `lib/utils/storage_key.dart:130` | unverified |
| `SettingBoxKey.liveQuality` | `liveQuality` | `lib/utils/storage_key.dart:131` | unverified |
| `SettingBoxKey.liveQualityCellular` | `liveQualityCellular` | `lib/utils/storage_key.dart:132` | unverified |
| `SettingBoxKey.fastForBackwardDuration` | `fastForBackwardDuration` | `lib/utils/storage_key.dart:133` | unverified |
| `SettingBoxKey.recordSearchHistory` | `recordSearchHistory` | `lib/utils/storage_key.dart:134` | unverified |
| `SettingBoxKey.showPgcTimeline` | `showPgcTimeline` | `lib/utils/storage_key.dart:135` | unverified |
| `SettingBoxKey.pageTransition` | `pageTransition` | `lib/utils/storage_key.dart:136` | unverified |
| `SettingBoxKey.optTabletNav` | `optTabletNav` | `lib/utils/storage_key.dart:137` | unverified |
| `SettingBoxKey.banWordForDyn` | `banWordForDyn` | `lib/utils/storage_key.dart:138` | unverified |
| `SettingBoxKey.enableLog` | `enableLog` | `lib/utils/storage_key.dart:139` | unverified |
| `SettingBoxKey.memberTab` | `memberTab` | `lib/utils/storage_key.dart:140` | unverified |
| `SettingBoxKey.dynamicDetailRatioV2` | `dynamicDetailRatioV2` | `lib/utils/storage_key.dart:141` | unverified |
| `SettingBoxKey.directExitOnBack` | `directExitOnBack` | `lib/utils/storage_key.dart:142` | unverified |
| `SettingBoxKey.quickFavId` | `quickFavId` | `lib/utils/storage_key.dart:143` | unverified |
| `SettingBoxKey.showFsScreenshotBtn` | `showFsScreenshotBtn` | `lib/utils/storage_key.dart:144` | unverified |
| `SettingBoxKey.showFsLockBtn` | `showFsLockBtn` | `lib/utils/storage_key.dart:145` | unverified |
| `SettingBoxKey.silentDownImg` | `silentDownImg` | `lib/utils/storage_key.dart:146` | unverified |
| `SettingBoxKey.showMemberShop` | `showMemberShop` | `lib/utils/storage_key.dart:147` | unverified |
| `SettingBoxKey.enablePlayAll` | `enablePlayAll` | `lib/utils/storage_key.dart:148` | unverified |
| `SettingBoxKey.enableTapDm` | `enableTapDm` | `lib/utils/storage_key.dart:149` | unverified |
| `SettingBoxKey.enableTwoFingerDoubleTapDm` | `enableTwoFingerDoubleTapDm` | `lib/utils/storage_key.dart:150` | unverified |
| `SettingBoxKey.setSystemBrightness` | `setSystemBrightness` | `lib/utils/storage_key.dart:151` | unverified |
| `SettingBoxKey.downloadPath` | `downloadPath` | `lib/utils/storage_key.dart:152` | unverified |
| `SettingBoxKey.cachePlayInfo` | `cachePlayInfo` | `lib/utils/storage_key.dart:153` | unverified |
| `SettingBoxKey.imageSavePath` | `imageSavePath` | `lib/utils/storage_key.dart:154` | unverified |
| `SettingBoxKey.followOrderType` | `followOrderType` | `lib/utils/storage_key.dart:155` | unverified |
| `SettingBoxKey.enableImgMenu` | `enableImgMenu` | `lib/utils/storage_key.dart:156` | unverified |
| `SettingBoxKey.showDynDispute` | `showDynDispute` | `lib/utils/storage_key.dart:157` | unverified |
| `SettingBoxKey.touchSlopH` | `touchSlopH` | `lib/utils/storage_key.dart:158` | unverified |
| `SettingBoxKey.floatingNavBar` | `floatingNavBar` | `lib/utils/storage_key.dart:159` | unverified |
| `SettingBoxKey.removeSafeArea` | `removeSafeArea` | `lib/utils/storage_key.dart:160` | unverified |
| `SettingBoxKey.angleDegrees` | `angleDegrees` | `lib/utils/storage_key.dart:161` | unverified |
| `SettingBoxKey.liveStream` | `liveStream` | `lib/utils/storage_key.dart:162` | unverified |
| `SettingBoxKey.enableDocProvider` | `enableDocProvider` | `lib/utils/storage_key.dart:163` | unverified |
| `SettingBoxKey.enableEmoteTooltip` | `enableEmoteTooltip` | `lib/utils/storage_key.dart:164` | unverified |
| `SettingBoxKey.mineTabs` | `mineTabs` | `lib/utils/storage_key.dart:165` | unverified |
| `SettingBoxKey.buvid` | `buvid` | `lib/utils/storage_key.dart:166` | unverified |
| `SettingBoxKey.blockAtOnlyReply` | `blockAtOnlyReply` | `lib/utils/storage_key.dart:167` | unverified |
| `SettingBoxKey.blockReplyAtCount` | `blockReplyAtCount` | `lib/utils/storage_key.dart:168` | unverified |
| `SettingBoxKey.filterIntro` | `filterIntro` | `lib/utils/storage_key.dart:169` | unverified |
| `SettingBoxKey.showRefreshFAB` | `showRefreshFAB` | `lib/utils/storage_key.dart:170` | unverified |
| `SettingBoxKey.autoWearMedal` | `autoWearMedal` | `lib/utils/storage_key.dart:171` | unverified |
| `SettingBoxKey.superChatType` | `superChatType` | `lib/utils/storage_key.dart:173` | unverified |
| `SettingBoxKey.enableFullScreenSC` | `enableFullScreenSC` | `lib/utils/storage_key.dart:174` | unverified |
| `SettingBoxKey.fullScreenSCOpacity` | `fullScreenSCOpacity` | `lib/utils/storage_key.dart:175` | unverified |
| `SettingBoxKey.fullScreenSCScale` | `fullScreenSCScale` | `lib/utils/storage_key.dart:176` | unverified |
| `SettingBoxKey.fullScreenSCWidth` | `fullScreenSCWidth` | `lib/utils/storage_key.dart:177` | unverified |
| `SettingBoxKey.minimizeOnExit` | `minimizeOnExit` | `lib/utils/storage_key.dart:179` | unverified |
| `SettingBoxKey.windowSize` | `windowSize` | `lib/utils/storage_key.dart:180` | unverified |
| `SettingBoxKey.windowPosition` | `windowPosition` | `lib/utils/storage_key.dart:181` | unverified |
| `SettingBoxKey.isWindowMaximized` | `isWindowMaximized` | `lib/utils/storage_key.dart:182` | unverified |
| `SettingBoxKey.showWindowTitleBar` | `showWindowTitleBar` | `lib/utils/storage_key.dart:183` | unverified |
| `SettingBoxKey.desktopVolume` | `desktopVolume` | `lib/utils/storage_key.dart:184` | unverified |
| `SettingBoxKey.showTrayIcon` | `showTrayIcon` | `lib/utils/storage_key.dart:185` | unverified |
| `SettingBoxKey.uiScale` | `uiScale` | `lib/utils/storage_key.dart:186` | unverified |
| `SettingBoxKey.subtitlePreferenceV2` | `subtitlePreferenceV2` | `lib/utils/storage_key.dart:188` | unverified |
| `SettingBoxKey.enableDragSubtitle` | `enableDragSubtitle` | `lib/utils/storage_key.dart:189` | unverified |
| `SettingBoxKey.subtitlePaddingH` | `subtitlePaddingH` | `lib/utils/storage_key.dart:190` | unverified |
| `SettingBoxKey.subtitlePaddingB` | `subtitlePaddingB` | `lib/utils/storage_key.dart:191` | unverified |
| `SettingBoxKey.subtitleBgOpacity` | `subtitleBgOpaticy` | `lib/utils/storage_key.dart:192` | unverified |
| `SettingBoxKey.subtitleStrokeWidth` | `subtitleStrokeWidth` | `lib/utils/storage_key.dart:193` | unverified |
| `SettingBoxKey.subtitleFontScale` | `subtitleFontScale` | `lib/utils/storage_key.dart:194` | unverified |
| `SettingBoxKey.subtitleFontScaleFS` | `subtitleFontScaleFS` | `lib/utils/storage_key.dart:195` | unverified |
| `SettingBoxKey.subtitleFontWeight` | `subtitleFontWeight` | `lib/utils/storage_key.dart:196` | unverified |
| `SettingBoxKey.webdavUri` | `webdavUri` | `lib/utils/storage_key.dart:198` | unverified |
| `SettingBoxKey.webdavUsername` | `webdavUsername` | `lib/utils/storage_key.dart:199` | unverified |
| `SettingBoxKey.webdavPassword` | `webdavPassword` | `lib/utils/storage_key.dart:200` | unverified |
| `SettingBoxKey.webdavDirectory` | `webdavDirectory` | `lib/utils/storage_key.dart:201` | unverified |
| `SettingBoxKey.enableSponsorBlock` | `enableSponsorBlock` | `lib/utils/storage_key.dart:203` | unverified |
| `SettingBoxKey.blockSettings` | `blockSettings` | `lib/utils/storage_key.dart:204` | unverified |
| `SettingBoxKey.blockLimit` | `blockLimit` | `lib/utils/storage_key.dart:205` | unverified |
| `SettingBoxKey.blockColor` | `blockColor` | `lib/utils/storage_key.dart:206` | unverified |
| `SettingBoxKey.blockUserID` | `blockUserID` | `lib/utils/storage_key.dart:207` | unverified |
| `SettingBoxKey.blockToast` | `blockToast` | `lib/utils/storage_key.dart:208` | unverified |
| `SettingBoxKey.blockServer` | `blockServer` | `lib/utils/storage_key.dart:209` | unverified |
| `SettingBoxKey.blockTrack` | `blockTrack` | `lib/utils/storage_key.dart:210` | unverified |
| `SettingBoxKey.enableShowDanmaku` | `enableShowDanmaku` | `lib/utils/storage_key.dart:212` | unverified |
| `SettingBoxKey.enableShowLiveDanmaku` | `enableShowLiveDanmaku` | `lib/utils/storage_key.dart:213` | unverified |
| `SettingBoxKey.pipNoDanmaku` | `pipNoDanmaku` | `lib/utils/storage_key.dart:214` | unverified |
| `SettingBoxKey.showVipDanmaku` | `showVipDanmaku` | `lib/utils/storage_key.dart:215` | unverified |
| `SettingBoxKey.mergeDanmaku` | `mergeDanmaku` | `lib/utils/storage_key.dart:216` | unverified |
| `SettingBoxKey.danmakuWeight` | `danmakuWeight` | `lib/utils/storage_key.dart:217` | unverified |
| `SettingBoxKey.danmakuBlockType` | `danmakuBlockType` | `lib/utils/storage_key.dart:218` | unverified |
| `SettingBoxKey.danmakuShowArea` | `danmakuShowArea` | `lib/utils/storage_key.dart:219` | unverified |
| `SettingBoxKey.danmakuOpacity` | `danmakuOpacity` | `lib/utils/storage_key.dart:220` | unverified |
| `SettingBoxKey.danmakuFontScale` | `danmakuFontScale` | `lib/utils/storage_key.dart:221` | unverified |
| `SettingBoxKey.danmakuFontScaleFS` | `danmakuFontScaleFS` | `lib/utils/storage_key.dart:222` | unverified |
| `SettingBoxKey.danmakuDuration` | `danmakuDuration` | `lib/utils/storage_key.dart:223` | unverified |
| `SettingBoxKey.danmakuStaticDuration` | `danmakuStaticDuration` | `lib/utils/storage_key.dart:224` | unverified |
| `SettingBoxKey.danmakuMassiveMode` | `danmakuMassiveMode` | `lib/utils/storage_key.dart:225` | unverified |
| `SettingBoxKey.danmakuFixedV` | `danmakuFixedV` | `lib/utils/storage_key.dart:226` | unverified |
| `SettingBoxKey.danmakuStatic2Scroll` | `danmakuStatic2Scroll` | `lib/utils/storage_key.dart:227` | unverified |
| `SettingBoxKey.danmakuLineHeight` | `danmakuLineHeight` | `lib/utils/storage_key.dart:228` | unverified |
| `SettingBoxKey.danmakuStrokeWidth` | `strokeWidth` | `lib/utils/storage_key.dart:229` | unverified |
| `SettingBoxKey.danmakuFontWeight` | `fontWeight` | `lib/utils/storage_key.dart:230` | unverified |
| `SettingBoxKey.systemProxyHost` | `systemProxyHost` | `lib/utils/storage_key.dart:232` | unverified |
| `SettingBoxKey.systemProxyPort` | `systemProxyPort` | `lib/utils/storage_key.dart:233` | unverified |
| `SettingBoxKey.themeMode` | `themeMode` | `lib/utils/storage_key.dart:235` | unverified |
| `SettingBoxKey.defaultTextScale` | `textScale` | `lib/utils/storage_key.dart:236` | unverified |
| `SettingBoxKey.appFontWeightV2` | `appFontWeightV2` | `lib/utils/storage_key.dart:237` | unverified |
| `SettingBoxKey.dynamicColor` | `dynamicColor` | `lib/utils/storage_key.dart:238` | unverified |
| `SettingBoxKey.customColor` | `customColor` | `lib/utils/storage_key.dart:239` | unverified |
| `SettingBoxKey.displayMode` | `displayMode` | `lib/utils/storage_key.dart:240` | unverified |
| `SettingBoxKey.smallCardWidth` | `smallCardWidth` | `lib/utils/storage_key.dart:241` | unverified |
| `SettingBoxKey.recommendCardWidth` | `recommendCardWidth` | `lib/utils/storage_key.dart:242` | unverified |
| `SettingBoxKey.dynamicsWaterfallFlow` | `dynamicsWaterfallFlow` | `lib/utils/storage_key.dart:243` | unverified |
| `SettingBoxKey.upPanelPosition` | `upPanelPosition` | `lib/utils/storage_key.dart:244` | unverified |
| `SettingBoxKey.dynamicsShowAllFollowedUp` | `dynamicsShowAllFollowedUp` | `lib/utils/storage_key.dart:245` | unverified |
| `SettingBoxKey.useSideBar` | `useSideBar` | `lib/utils/storage_key.dart:246` | unverified |
| `SettingBoxKey.hideSideBarLabel` | `hideSideBarLabel` | `lib/utils/storage_key.dart:247` | unverified |
| `SettingBoxKey.enableMYBar` | `enableMYBar` | `lib/utils/storage_key.dart:248` | unverified |
| `SettingBoxKey.hideTopBar` | `hideSearchBar` | `lib/utils/storage_key.dart:249` | unverified |
| `SettingBoxKey.hideBottomBar` | `hideTabBar` | `lib/utils/storage_key.dart:250` | unverified |
| `SettingBoxKey.barHideType` | `barHideType` | `lib/utils/storage_key.dart:251` | unverified |
| `SettingBoxKey.tabBarSort` | `tabBarSort` | `lib/utils/storage_key.dart:252` | unverified |
| `SettingBoxKey.dynamicBadgeMode` | `dynamicBadgeMode` | `lib/utils/storage_key.dart:253` | unverified |
| `SettingBoxKey.msgBadgeMode` | `msgBadgeMode` | `lib/utils/storage_key.dart:254` | unverified |
| `SettingBoxKey.msgUnReadTypeV2` | `msgUnReadTypeV2` | `lib/utils/storage_key.dart:255` | unverified |
| `SettingBoxKey.navBarSort` | `navBarSort` | `lib/utils/storage_key.dart:256` | unverified |
| `SettingBoxKey.tempPlayerConf` | `tempPlayerConf` | `lib/utils/storage_key.dart:257` | unverified |
| `SettingBoxKey.reduceLuxColor` | `reduceLuxColor` | `lib/utils/storage_key.dart:258` | unverified |
| `SettingBoxKey.liveCdnUrl` | `liveCdnUrl` | `lib/utils/storage_key.dart:259` | unverified |
| `SettingBoxKey.saveReply` | `saveReply` | `lib/utils/storage_key.dart:260` | unverified |
| `SettingBoxKey.appFont` | `appFont` | `lib/utils/storage_key.dart:261` | unverified |
| `SettingBoxKey.foldDepth` | `foldDepth` | `lib/utils/storage_key.dart:262` | unverified |
| `VideoBoxKey.playRepeat` | `playRepeat` | `lib/utils/storage_key.dart:274` | unverified |
| `VideoBoxKey.playSpeedDefault` | `playSpeedDefault` | `lib/utils/storage_key.dart:275` | unverified |
| `VideoBoxKey.longPressSpeedDefault` | `longPressSpeedDefault` | `lib/utils/storage_key.dart:276` | unverified |
| `VideoBoxKey.speedsList` | `speedsList` | `lib/utils/storage_key.dart:277` | unverified |
| `VideoBoxKey.cacheVideoFit` | `cacheVideoFit` | `lib/utils/storage_key.dart:278` | unverified |

## Original README checklist

| Section | Feature | Original checkbox | Native verification |
|---|---|---|---|
| 适配平台 | Android | checked | unverified |
| 适配平台 | iOS | checked | unverified |
| 适配平台 | Pad | checked | unverified |
| 适配平台 | Windows | checked | unverified |
| 适配平台 | Linux | checked | unverified |
| refactor | gRPC [wip] | unchecked | unverified |
| refactor | 用户界面 | checked | unverified |
| refactor | 其他 | checked | unverified |
| feat | 编辑动态 | checked | unverified |
| feat | DLNA 投屏 | checked | unverified |
| feat | 离线缓存/播放 | checked | unverified |
| feat | 移动端支持点击弹幕悬停，点赞、复制、举报 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | 播放音频 | checked | unverified |
| feat | 跳过番剧片头/片尾 | checked | unverified |
| feat | 安卓端 `loudnorm` 适配 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | Win/Mac 支持极验、短信登录 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | 视频截取动图 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | AI 原声翻译 | checked | unverified |
| feat | SuperChat | checked | unverified |
| feat | 播放课堂视频 | checked | unverified |
| feat | 发起投票 | checked | unverified |
| feat | 发布动态/评论支持`富文本编辑`/`表情显示`/`@用户` | checked | unverified |
| feat | 修改消息设置 | checked | unverified |
| feat | 修改聊天设置 | checked | unverified |
| feat | 展示折叠消息 | checked | unverified |
| feat | 查看用户图文 | checked | unverified |
| feat | 动态话题 | checked | unverified |
| feat | 直播分区 | checked | unverified |
| feat | 分享`视频`/`番剧`/`动态`/`专栏`/`直播`至消息 | checked | unverified |
| feat | 创建/修改/删除关注分组 | checked | unverified |
| feat | 移除粉丝 | checked | unverified |
| feat | 直播弹幕发送表情 | checked | unverified |
| feat | 收藏夹排序 | checked | unverified |
| feat | 稍后再看 ~~`未看`~~ / `未看完` / ~~`已看完`~~ 分类 | checked | unverified |
| feat | WebDAV 备份/恢复设置 | checked | unverified |
| feat | 保存评论/动态 | checked | unverified |
| feat | 高级弹幕 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | 取消/置顶评论 | checked | unverified |
| feat | 记笔记 | checked | unverified |
| feat | 多账号支持 by [@My-Responsitories](https://github.com/My-Responsitories) | checked | unverified |
| feat | 屏蔽带货动态/评论 | checked | unverified |
| feat | 互动视频 | checked | unverified |
| feat | 发评/动态反诈 | checked | unverified |
| feat | 高能进度条 | checked | unverified |
| feat | 滑动跳转预览视频缩略图 | checked | unverified |
| feat | Live Photo | checked | unverified |
| feat | 复制/移动/排序收藏夹/稍后再看视频 | checked | unverified |
| feat | 超分辨率 | checked | unverified |
| feat | 合并弹幕 | checked | unverified |
| feat | 会员彩色弹幕 | checked | unverified |
| feat | 播放全部/继续播放/倒序播放 | checked | unverified |
| feat | Cookie登录 | checked | unverified |
| feat | 显示视频分段信息 | checked | unverified |
| feat | 调节字幕大小 | checked | unverified |
| feat | 调节全屏弹幕大小 | checked | unverified |
| feat | 收藏夹/稍后再看多选删除 | checked | unverified |
| feat | 搜索用户动态 | checked | unverified |
| feat | 直播弹幕 | checked | unverified |
| feat | 修改头像/用户名/签名/性别/生日 | checked | unverified |
| feat | 创建/编辑/删除收藏夹 | checked | unverified |
| feat | 评论楼中楼查看对话 | checked | unverified |
| feat | 评论楼中楼定位点击查看的评论 | checked | unverified |
| feat | 评论楼中楼按热度/时间排序 | checked | unverified |
| feat | 评论点踩 | checked | unverified |
| feat | 私信发图 | checked | unverified |
| feat | 投币动画 | checked | unverified |
| feat | 取消/追番，更新追番状态 | checked | unverified |
| feat | 取消/订阅合集 | checked | unverified |
| feat | SponsorBlock | checked | unverified |
| feat | 显示视频完整合集 | checked | unverified |
| feat | 三连动画 | checked | unverified |
| feat | 番剧三连 | checked | unverified |
| feat | 带图评论 | checked | unverified |
| feat | 视频TAG | checked | unverified |
| feat | 筛选搜索 | checked | unverified |
| feat | 转发动态 | checked | unverified |
| feat | 合集图片 | checked | unverified |
| feat | 删除/置顶/撤回私信 | checked | unverified |
| feat | 举报用户/评论/视频/动态 | checked | unverified |
| feat | 删除/发布/置顶文本/图片动态 | checked | unverified |
| feat | 其他 | checked | unverified |
| opt | 专栏界面 | checked | unverified |
| opt | 私信界面 | checked | unverified |
| opt | 收藏面板 | checked | unverified |
| opt | PIP | checked | unverified |
| opt | 视频封面 | checked | unverified |
| opt | 回复界面 | checked | unverified |
| opt | 系统通知 | checked | unverified |
| opt | 评论显示 | checked | unverified |
| opt | 亮度调节 | checked | unverified |
| opt | 视频播放 | checked | unverified |
| opt | 视频staff | checked | unverified |
| opt | 防止bottomsheet遮挡全屏视频 | checked | unverified |
| opt | 其他 | checked | unverified |
| fix | 番剧分集点赞/投币/收藏 | checked | unverified |
| fix | bugs | checked | unverified |
| 功能 | 推荐视频列表(app端) | checked | unverified |
| 功能 | 最热视频列表 | checked | unverified |
| 功能 | 热门直播 | checked | unverified |
| 功能 | 番剧列表 | checked | unverified |
| 功能 | 屏蔽黑名单内用户视频 | checked | unverified |
| 功能 | 无痕模式（播放视为未登录） | checked | unverified |
| 功能 | 游客模式（推荐视为未登录） | checked | unverified |
| 功能 | 用户相关 | checked | unverified |
| 功能 | 粉丝、关注用户、拉黑用户查看 | checked | unverified |
| 功能 | 用户主页查看 | checked | unverified |
| 功能 | 关注/取关用户 | checked | unverified |
| 功能 | 离线缓存 | checked | unverified |
| 功能 | 稍后再看 | checked | unverified |
| 功能 | 观看记录 | checked | unverified |
| 功能 | 我的收藏 | checked | unverified |
| 功能 | 站内私信 | checked | unverified |
| 功能 | 动态相关 | checked | unverified |
| 功能 | 全部、投稿、番剧分类查看 | checked | unverified |
| 功能 | 动态评论查看 | checked | unverified |
| 功能 | 动态评论回复功能 | checked | unverified |
| 功能 | 视频播放相关 | checked | unverified |
| 功能 | 双击快进/快退 | checked | unverified |
| 功能 | 双击播放/暂停 | checked | unverified |
| 功能 | 垂直方向调节亮度/音量 | checked | unverified |
| 功能 | 垂直方向上滑全屏、下滑退出全屏 | checked | unverified |
| 功能 | 水平方向手势快进/快退 | checked | unverified |
| 功能 | 全屏方向设置 | checked | unverified |
| 功能 | 倍速选择/长按2倍速 | checked | unverified |
| 功能 | 硬件加速（视机型而定） | checked | unverified |
| 功能 | 画质选择（高清画质未解锁） | checked | unverified |
| 功能 | 音质选择（视视频而定） | checked | unverified |
| 功能 | 解码格式选择（视视频而定） | checked | unverified |
| 功能 | 弹幕 | checked | unverified |
| 功能 | 字幕 | checked | unverified |
| 功能 | 记忆播放 | checked | unverified |
| 功能 | 视频比例：高度/宽度适应、填充、包含等 | checked | unverified |
| 功能 | 搜索相关 | checked | unverified |
| 功能 | 热搜 | checked | unverified |
| 功能 | 搜索历史 | checked | unverified |
| 功能 | 默认搜索词 | checked | unverified |
| 功能 | 投稿、番剧、直播间、用户搜索 | checked | unverified |
| 功能 | 视频搜索排序、按时长筛选 | checked | unverified |
| 功能 | 视频详情页相关 | checked | unverified |
| 功能 | 视频选集(分p)切换 | checked | unverified |
| 功能 | 点赞、投币、收藏/取消收藏 | checked | unverified |
| 功能 | 相关视频查看 | checked | unverified |
| 功能 | 评论用户身份标识 | checked | unverified |
| 功能 | 评论(排序)查看、二楼评论查看 | checked | unverified |
| 功能 | 主楼、二楼评论回复功能 | checked | unverified |
| 功能 | 评论点赞 | checked | unverified |
| 功能 | 评论笔记图片查看、保存 | checked | unverified |
| 功能 | 设置相关 | checked | unverified |
| 功能 | 画质、音质、解码方式预设 | checked | unverified |
| 功能 | 图片质量设定 | checked | unverified |
| 功能 | 主题模式：亮色/暗色/跟随系统 | checked | unverified |
| 功能 | 震动反馈(可选) | checked | unverified |
| 功能 | 高帧率 | checked | unverified |
| 功能 | 自动全屏 | checked | unverified |
| 功能 | 横屏适配 | checked | unverified |
| 功能 | 等等 | unchecked | unverified |

## Public HTTP-layer methods

Verb and endpoint columns are statically observed references, not runtime traces. Empty entries can denote wrappers or non-network helpers and require review.

| Source method | Endpoints referenced | Verbs observed | Native verification |
|---|---|---|---|
| `lib/http/black.dart:8` `blackList` | blackList | get | unverified |
| `lib/http/danmaku.dart:9` `shootDanmaku` | shootDanmaku | post | unverified |
| `lib/http/danmaku.dart:63` `danmakuLike` | danmakuLike | post | unverified |
| `lib/http/danmaku.dart:92` `danmakuReport` | danmakuReport | post | unverified |
| `lib/http/danmaku.dart:137` `danmakuRecall` | danmakuRecall | post | unverified |
| `lib/http/danmaku.dart:159` `danmakuEditState` | danmakuRecall | post | unverified |
| `lib/http/danmaku_block.dart:9` `danmakuFilter` | danmakuFilter | get | unverified |
| `lib/http/danmaku_block.dart:18` `danmakuFilterDel` | danmakuFilterDel | post | unverified |
| `lib/http/danmaku_block.dart:34` `danmakuFilterAdd` | danmakuFilterAdd | post | unverified |
| `lib/http/download.dart:19` `getVideoUrl` |  | get | unverified |
| `lib/http/dynamics.dart:36` `followDynamic` | followDynamic | get | unverified |
| `lib/http/dynamics.dart:73` `followUp` | followUp | get | unverified |
| `lib/http/dynamics.dart:88` `dynUpList` | dynUplist | get | unverified |
| `lib/http/dynamics.dart:104` `followings` | followings | get | unverified |
| `lib/http/dynamics.dart:151` `thumbDynamic` | thumbDynamic | post | unverified |
| `lib/http/dynamics.dart:178` `createDynamic` | createDynamic | post | unverified |
| `lib/http/dynamics.dart:266` `dynamicDetail` | dynamicDetail | get | unverified |
| `lib/http/dynamics.dart:299` `setTop` | setTopDyn | post | unverified |
| `lib/http/dynamics.dart:318` `rmTop` | rmTopDyn | post | unverified |
| `lib/http/dynamics.dart:337` `articleInfo` | articleInfo | get | unverified |
| `lib/http/dynamics.dart:356` `articleView` | articleView | get | unverified |
| `lib/http/dynamics.dart:374` `opusDetail` | opusDetail | get | unverified |
| `lib/http/dynamics.dart:392` `voteInfo` | voteInfo | get | unverified |
| `lib/http/dynamics.dart:407` `doVote` | doVote | post | unverified |
| `lib/http/dynamics.dart:439` `topicTop` | topicTop | get | unverified |
| `lib/http/dynamics.dart:459` `topicFeed` | topicFeed | get | unverified |
| `lib/http/dynamics.dart:487` `topicFold` | topicFold | get | unverified |
| `lib/http/dynamics.dart:510` `articleList` | articleList | get | unverified |
| `lib/http/dynamics.dart:527` `dynReserve` | dynReserve | post | unverified |
| `lib/http/dynamics.dart:552` `dynTopicRcmd` | dynTopicRcmd | get | unverified |
| `lib/http/dynamics.dart:574` `dynPic` | dynPic | get | unverified |
| `lib/http/dynamics.dart:593` `dynMention` | dynMention | get | unverified |
| `lib/http/dynamics.dart:612` `createVote` | createVote | post | unverified |
| `lib/http/dynamics.dart:625` `updateVote` | updateVote | post | unverified |
| `lib/http/dynamics.dart:638` `createReserve` | createReserve | post | unverified |
| `lib/http/dynamics.dart:662` `updateReserve` | updateReserve | post | unverified |
| `lib/http/dynamics.dart:688` `reserveInfo` | reserveInfo | get | unverified |
| `lib/http/dynamics.dart:706` `followeeVotes` | followeeVotes | get | unverified |
| `lib/http/dynamics.dart:726` `dynPrivatePubSetting` | dynPrivatePubSetting | post | unverified |
| `lib/http/dynamics.dart:753` `editDyn` | editDyn | post | unverified |
| `lib/http/dynamics.dart:832` `bubble` | bubble | get | unverified |
| `lib/http/dynamics.dart:858` `dynReaction` | dynReaction | get | unverified |
| `lib/http/fan.dart:8` `fans` | fans | get | unverified |
| `lib/http/fav.dart:21` `favFavFolder` | favFavFolder | post | unverified |
| `lib/http/fav.dart:37` `unfavFavFolder` | unfavFavFolder | post | unverified |
| `lib/http/fav.dart:53` `userFavFolderDetail` | favResourceList | get | unverified |
| `lib/http/fav.dart:85` `cancelSub` | unfavFolder, unfavSeason | post | unverified |
| `lib/http/fav.dart:114` `favSeasonList` | favSeasonList | get | unverified |
| `lib/http/fav.dart:137` `favPugv` | favPugv | get | unverified |
| `lib/http/fav.dart:157` `addFavPugv` | addFavPugv | post | unverified |
| `lib/http/fav.dart:173` `delFavPugv` | delFavPugv | post | unverified |
| `lib/http/fav.dart:189` `favTopic` | favTopicList | get | unverified |
| `lib/http/fav.dart:207` `addFavTopic` | addFavTopic | post | unverified |
| `lib/http/fav.dart:223` `delFavTopic` | delFavTopic | post | unverified |
| `lib/http/fav.dart:239` `likeTopic` | likeTopic | post | unverified |
| `lib/http/fav.dart:261` `favArticle` | favArticle | get | unverified |
| `lib/http/fav.dart:278` `addFavArticle` | addFavArticle | post | unverified |
| `lib/http/fav.dart:298` `delFavArticle` | delFavArticle | post | unverified |
| `lib/http/fav.dart:318` `userNoteList` | userNoteList | get | unverified |
| `lib/http/fav.dart:339` `noteList` | noteList | get | unverified |
| `lib/http/fav.dart:360` `delNote` | delNote, delPublishNote | post | unverified |
| `lib/http/fav.dart:381` `favPgc` | favPgc | get | unverified |
| `lib/http/fav.dart:404` `userfavFolder` | userFavFolder | get | unverified |
| `lib/http/fav.dart:424` `sortFavFolder` | sortFavFolder | post | unverified |
| `lib/http/fav.dart:446` `sortFav` | sortFav | post | unverified |
| `lib/http/fav.dart:470` `cleanFav` | cleanFav | post | unverified |
| `lib/http/fav.dart:491` `deleteFolder` | deleteFolder | post | unverified |
| `lib/http/fav.dart:512` `addOrEditFolder` | addFolder, editFolder | post | unverified |
| `lib/http/fav.dart:541` `favFolderInfo` | favFolderInfo | get | unverified |
| `lib/http/fav.dart:557` `seasonFav` | favSeason, unfavSeason | post | unverified |
| `lib/http/fav.dart:579` `spaceFav` | spaceFav | get | unverified |
| `lib/http/fav.dart:614` `communityAction` | communityAction | post | unverified |
| `lib/http/fav.dart:639` `favVideo` | favVideo | post | unverified |
| `lib/http/fav.dart:662` `unfavAll` | unfavAll | post | unverified |
| `lib/http/fav.dart:682` `copyOrMoveFav` | copyFav, copyToview, moveFav, moveToview | post | unverified |
| `lib/http/fav.dart:715` `allFavFolders` | favFolder | get | unverified |
| `lib/http/fav.dart:728` `videoInFolder` | favFolder | get | unverified |
| `lib/http/follow.dart:10` `followings` | followings | get | unverified |
| `lib/http/follow.dart:33` `sortFollowTag` | sortFollowTag | post | unverified |
| `lib/http/init.dart:38` `setCookie` |  |  | unverified |
| `lib/http/init.dart:54` `setCoin` |  |  | unverified |
| `lib/http/init.dart:61` `buvidActive` | activateBuvidApi | post | unverified |
| `lib/http/init.dart:372` `responseBytesDecoder` |  |  | unverified |
| `lib/http/live.dart:40` `sendLiveMsg` | sendLiveMsg | post | unverified |
| `lib/http/live.dart:84` `liveRoomInfo` | liveRoomInfo | get | unverified |
| `lib/http/live.dart:116` `liveRoomInfoH5` | liveRoomInfoH5 | get | unverified |
| `lib/http/live.dart:130` `liveRoomDmPrefetch` | liveRoomDmPrefetch | get | unverified |
| `lib/http/live.dart:158` `liveRoomGetDanmakuToken` | liveRoomDmToken | get | unverified |
| `lib/http/live.dart:179` `getLiveEmoticons` | getLiveEmoticons | get | unverified |
| `lib/http/live.dart:196` `liveFeedIndex` | liveFeedIndex | get | unverified |
| `lib/http/live.dart:250` `liveFollow` | liveFollow | get | unverified |
| `lib/http/live.dart:267` `liveSecondList` | liveSecondList | get | unverified |
| `lib/http/live.dart:328` `liveAreaList` | liveAreaList | get | unverified |
| `lib/http/live.dart:359` `getLiveFavTag` | getLiveFavTag | get | unverified |
| `lib/http/live.dart:392` `setLiveFavTag` | setLiveFavTag | post | unverified |
| `lib/http/live.dart:424` `liveRoomAreaList` | liveRoomAreaList | get | unverified |
| `lib/http/live.dart:458` `liveSearch` | liveSearch | get | unverified |
| `lib/http/live.dart:493` `getLiveInfoByUser` | getLiveInfoByUser | get | unverified |
| `lib/http/live.dart:512` `liveSetSilent` | liveSetSilent | post | unverified |
| `lib/http/live.dart:534` `addShieldKeyword` | addShieldKeyword | post | unverified |
| `lib/http/live.dart:554` `delShieldKeyword` | delShieldKeyword | post | unverified |
| `lib/http/live.dart:574` `liveShieldUser` | liveShieldUser | post | unverified |
| `lib/http/live.dart:598` `liveLikeReport` | liveLikeReport | post | unverified |
| `lib/http/live.dart:624` `superChatMsg` | superChatMsg | get | unverified |
| `lib/http/live.dart:644` `liveDmReport` | liveDmReport | post | unverified |
| `lib/http/live.dart:684` `liveContributionRank` | liveContributionRank | get | unverified |
| `lib/http/live.dart:714` `superChatReport` | superChatReport | post | unverified |
| `lib/http/live.dart:750` `liveMedalWall` | liveMedalWall | get | unverified |
| `lib/http/live.dart:764` `liveFeedback` | liveFeedback | get | unverified |
| `lib/http/live.dart:801` `liveMedalName` | liveMasterInfo | get | unverified |
| `lib/http/live.dart:817` `liveTraceE` | liveTraceE | post | unverified |
| `lib/http/live.dart:847` `liveTraceX` | liveTraceX | post | unverified |
| `lib/http/live.dart:888` `fansMedalPanel` | fansMedalPanel | get | unverified |
| `lib/http/live.dart:910` `userMedalInfo` | userMedalInfo | get | unverified |
| `lib/http/live.dart:928` `wearFansMedal` | wearFansMedal | post | unverified |
| `lib/http/live.dart:950` `takeOffFansMedal` | takeOffFansMedal | post | unverified |
| `lib/http/live.dart:969` `delFansMedal` | delFansMedal | post | unverified |
| `lib/http/live.dart:989` `liveConfigPlugs` | liveConfigPlugs | get | unverified |
| `lib/http/live.dart:998` `liveEditPlugs` | liveEditPlugs | post | unverified |
| `lib/http/login.dart:34` `getHDcode` | getTVCode | post | unverified |
| `lib/http/login.dart:57` `codePoll` | qrcodePoll | post | unverified |
| `lib/http/login.dart:85` `getWebKey` | getWebKey | get | unverified |
| `lib/http/login.dart:95` `sendSmsCode` | appSmsCode | post | unverified |
| `lib/http/login.dart:200` `loginByPwd` | loginByPwdApi | post | unverified |
| `lib/http/login.dart:283` `loginBySms` | logInByAppSms | post | unverified |
| `lib/http/login.dart:345` `safeCenterGetInfo` | safeCenterGetInfo | get | unverified |
| `lib/http/login.dart:366` `isGeetestConfigUnavailable` |  |  | unverified |
| `lib/http/login.dart:384` `preCapture` | preCapture | post | unverified |
| `lib/http/login.dart:400` `safeCenterSmsCode` | safeCenterSmsCode | post | unverified |
| `lib/http/login.dart:458` `safeCenterSmsVerify` | safeCenterSmsVerify | post | unverified |
| `lib/http/login.dart:500` `safeCenterSecVerify` | safeCenterSecVerify | post | unverified |
| `lib/http/login.dart:533` `webExchangeCookie` | webExchangeCookie | post | unverified |
| `lib/http/login.dart:572` `oauth2AccessToken` | oauth2AccessToken | post | unverified |
| `lib/http/login.dart:615` `logout` | logout | post | unverified |
| `lib/http/login.dart:631` `loginDevices` | loginDevices | get | unverified |
| `lib/http/match.dart:8` `matchInfo` | matchInfo | get | unverified |
| `lib/http/member.dart:42` `reportMember` | reportMember | post | unverified |
| `lib/http/member.dart:64` `spaceArticle` | spaceArticle | get | unverified |
| `lib/http/member.dart:98` `seasonSeriesList` | seasonSeries | get | unverified |
| `lib/http/member.dart:119` `spaceArchive` |  | get | unverified |
| `lib/http/member.dart:169` `spaceAudio` | spaceAudio | get | unverified |
| `lib/http/member.dart:190` `spaceCheese` | spaceCheese | get | unverified |
| `lib/http/member.dart:253` `space` | space | get | unverified |
| `lib/http/member.dart:286` `memberInfo` | memberInfo | get | unverified |
| `lib/http/member.dart:320` `memberStat` | userStat | get | unverified |
| `lib/http/member.dart:332` `memberCardInfo` | memberCardInfo | get | unverified |
| `lib/http/member.dart:349` `searchArchive` | searchArchive | get | unverified |
| `lib/http/member.dart:394` `seasonSeriesWeb` |  | get | unverified |
| `lib/http/member.dart:439` `memberDynamic` | memberDynamic | get | unverified |
| `lib/http/member.dart:485` `dynSearch` | dynSearch | get | unverified |
| `lib/http/member.dart:510` `followUpTags` | followUpTag | get | unverified |
| `lib/http/member.dart:523` `specialAction` | addSpecial, delSpecial | post | unverified |
| `lib/http/member.dart:543` `addUsers` | addUsers | post | unverified |
| `lib/http/member.dart:566` `followUpGroup` | followUpGroup | get | unverified |
| `lib/http/member.dart:598` `createFollowTag` | createFollowTag | post | unverified |
| `lib/http/member.dart:618` `updateFollowTag` | updateFollowTag | post | unverified |
| `lib/http/member.dart:642` `delFollowTag` | delFollowTag | post | unverified |
| `lib/http/member.dart:663` `getTopVideo` | getTopVideoApi | get | unverified |
| `lib/http/member.dart:677` `memberView` | getMemberViewApi | get | unverified |
| `lib/http/member.dart:690` `getfollowSearch` | followSearch | get | unverified |
| `lib/http/member.dart:722` `spaceOpus` | spaceOpus | get | unverified |
| `lib/http/member.dart:745` `upowerRank` | upowerRank | get | unverified |
| `lib/http/member.dart:769` `coinArc` | coinArc | get | unverified |
| `lib/http/member.dart:788` `likeArc` | likeArc | get | unverified |
| `lib/http/member.dart:807` `spaceShop` | spaceShop | post | unverified |
| `lib/http/member.dart:837` `memberGuard` | memberGuard | get | unverified |
| `lib/http/msg.dart:23` `msgFeedReplyMe` | msgFeedReply | get | unverified |
| `lib/http/msg.dart:45` `msgFeedAtMe` | msgFeedAt | get | unverified |
| `lib/http/msg.dart:67` `msgFeedLikeMe` | msgFeedLike | get | unverified |
| `lib/http/msg.dart:89` `msgLikeDetail` | msgLikeDetail | get | unverified |
| `lib/http/msg.dart:113` `msgFeedNotify` | msgSysNotify | get | unverified |
| `lib/http/msg.dart:138` `msgSysUpdateCursor` | msgSysUpdateCursor | get | unverified |
| `lib/http/msg.dart:154` `uploadImage` | uploadImage | post | unverified |
| `lib/http/msg.dart:175` `uploadBfs` | uploadBfs | post | unverified |
| `lib/http/msg.dart:198` `createTextDynamic` | createTextDynamic | post | unverified |
| `lib/http/msg.dart:222` `removeDynamic` | removeDynamic | post | unverified |
| `lib/http/msg.dart:246` `removeMsg` | removeMsg | post | unverified |
| `lib/http/msg.dart:270` `delMsgfeed` | delMsgfeed | post | unverified |
| `lib/http/msg.dart:294` `delSysMsg` | delSysMsg | post | unverified |
| `lib/http/msg.dart:319` `setTop` | setTop | post | unverified |
| `lib/http/msg.dart:346` `ackSessionMsg` | ackSessionMsg | get | unverified |
| `lib/http/msg.dart:425` `msgSetNotice` | msgSetNotice | post | unverified |
| `lib/http/msg.dart:453` `setMsgDnd` | setMsgDnd | post | unverified |
| `lib/http/msg.dart:479` `setPushSs` | setPushSs | post | unverified |
| `lib/http/msg.dart:503` `imUserInfos` | imUserInfos | get | unverified |
| `lib/http/msg.dart:528` `getSessionSs` | getSessionSs | get | unverified |
| `lib/http/msg.dart:549` `getMsgDnd` | getMsgDnd | get | unverified |
| `lib/http/msg.dart:575` `msgUnread` | msgUnread | get | unverified |
| `lib/http/msg.dart:592` `msgFeedUnread` | msgFeedUnread | get | unverified |
| `lib/http/msg.dart:608` `imMsgReport` | imMsgReport | post | unverified |
| `lib/http/music.dart:11` `bgmDetail` | bgmDetail | get | unverified |
| `lib/http/music.dart:26` `wishUpdate` | wishUpdate | post | unverified |
| `lib/http/music.dart:46` `bgmRecommend` | bgmRecommend | get | unverified |
| `lib/http/pgc.dart:15` `pgcIndexResult` | pgcIndexResult | get | unverified |
| `lib/http/pgc.dart:40` `pgcIndexCondition` | pgcIndexCondition | get | unverified |
| `lib/http/pgc.dart:60` `pgcIndex` | pgcIndexResult | get | unverified |
| `lib/http/pgc.dart:93` `pgcTimeline` | pgcTimeline | get | unverified |
| `lib/http/pgc.dart:113` `pgcReview` |  | get | unverified |
| `lib/http/pgc.dart:136` `pgcReviewLike` | pgcReviewLike | post | unverified |
| `lib/http/pgc.dart:157` `pgcReviewDislike` | pgcReviewDislike | post | unverified |
| `lib/http/pgc.dart:178` `pgcReviewPost` | pgcReviewPost | post | unverified |
| `lib/http/pgc.dart:202` `pgcReviewMod` | pgcReviewMod | post | unverified |
| `lib/http/pgc.dart:226` `pgcReviewDel` | pgcReviewDel | post | unverified |
| `lib/http/pgc.dart:246` `seasonStatus` | seasonStatus | get | unverified |
| `lib/http/refresh.dart:11` `oauthInfo` | oauthInfo | get | unverified |
| `lib/http/refresh.dart:34` `refreshToken` | refreshToken | post | unverified |
| `lib/http/refresh.dart:58` `confirmRefresh` | confirmRefresh | post | unverified |
| `lib/http/reply.dart:21` `replyList` | replyList | get | unverified |
| `lib/http/reply.dart:59` `replyReplyList` | replyReplyList | get | unverified |
| `lib/http/reply.dart:91` `hateReply` | hateReply | post | unverified |
| `lib/http/reply.dart:116` `likeReply` | likeReply | post | unverified |
| `lib/http/reply.dart:140` `getEmoteList` | myEmote | get | unverified |
| `lib/http/reply.dart:157` `replyTop` | replyTop | post | unverified |
| `lib/http/reply.dart:181` `report` | replyReport | post | unverified |
| `lib/http/reply.dart:212` `replyInteraction` | replyInteraction | get | unverified |
| `lib/http/reply.dart:235` `replySubjectModify` | replySubjectModify | post | unverified |
| `lib/http/search.dart:23` `searchSuggest` | searchSuggest | get | unverified |
| `lib/http/search.dart:124` `ab2c` |  |  | unverified |
| `lib/http/search.dart:128` `ab2cWithDimension` | ab2c | get | unverified |
| `lib/http/search.dart:153` `pgcInfo` | pgcInfo | get | unverified |
| `lib/http/search.dart:171` `pugvInfo` | pugvInfo | get | unverified |
| `lib/http/search.dart:203` `searchTrending` | searchTrending | get | unverified |
| `lib/http/search.dart:222` `searchRecommend` | searchRecommend | get | unverified |
| `lib/http/search.dart:243` `topicPubSearch` | topicPubSearch | get | unverified |
| `lib/http/sponsor_block.dart:78` `getSkipSegments` | skipSegments |  | unverified |
| `lib/http/sponsor_block.dart:95` `voteOnSponsorTime` | voteOnSponsorTime |  | unverified |
| `lib/http/sponsor_block.dart:113` `viewedVideoSponsorTime` | viewedVideoSponsorTime |  | unverified |
| `lib/http/sponsor_block.dart:121` `ready` | ready |  | unverified |
| `lib/http/sponsor_block.dart:129` `userInfo` | userInfo |  | unverified |
| `lib/http/sponsor_block.dart:146` `postSkipSegments` | skipSegments |  | unverified |
| `lib/http/sponsor_block.dart:191` `getPortVideo` | portVideo |  | unverified |
| `lib/http/sponsor_block.dart:213` `postPortVideo` | portVideo |  | unverified |
| `lib/http/user.dart:38` `userInfo` | userInfo | get | unverified |
| `lib/http/user.dart:49` `userStatOwner` | userStatOwner | get | unverified |
| `lib/http/user.dart:59` `seeYouLater` | seeYouLater | get | unverified |
| `lib/http/user.dart:86` `historyList` | historyList | get | unverified |
| `lib/http/user.dart:111` `pauseHistory` | pauseHistory | post | unverified |
| `lib/http/user.dart:137` `historyStatus` | historyStatus | get | unverified |
| `lib/http/user.dart:150` `clearHistory` | clearHistory | post | unverified |
| `lib/http/user.dart:171` `toViewLater` | toViewLater | post | unverified |
| `lib/http/user.dart:195` `toViewDel` | toViewDel | post | unverified |
| `lib/http/user.dart:234` `toViewClear` | toViewClear | post | unverified |
| `lib/http/user.dart:251` `delHistory` | delHistory | post | unverified |
| `lib/http/user.dart:275` `userRelation` | relation | get | unverified |
| `lib/http/user.dart:290` `searchHistory` | searchHistory | get | unverified |
| `lib/http/user.dart:312` `userSubFolder` | userSubFolder | get | unverified |
| `lib/http/user.dart:333` `videoTags` | videoTags | get | unverified |
| `lib/http/user.dart:353` `getMediaList` | mediaList | get | unverified |
| `lib/http/user.dart:387` `getCoin` | getCoin | get | unverified |
| `lib/http/user.dart:396` `dynamicReport` | dynamicReport | post | unverified |
| `lib/http/user.dart:422` `spaceSetting` | spaceSetting | get | unverified |
| `lib/http/user.dart:436` `spaceSettingMod` | spaceSettingMod | post | unverified |
| `lib/http/user.dart:454` `vipExpAdd` | vipExpAdd | post | unverified |
| `lib/http/user.dart:469` `coinLog` | coinLog | get | unverified |
| `lib/http/user.dart:484` `loginLog` | loginLog | get | unverified |
| `lib/http/user.dart:499` `expLog` | expLog | get | unverified |
| `lib/http/user.dart:514` `getUserRealName` | userRealName | get | unverified |
| `lib/http/user.dart:533` `followedUp` | followedUp | get | unverified |
| `lib/http/user.dart:555` `sameFollowing` | sameFollowing | get | unverified |
| `lib/http/user.dart:577` `spaceReserve` | spaceReserve, spaceReserveCancel | post | unverified |
| `lib/http/validate.dart:8` `gaiaVgateRegister` | gaiaVgateRegister | post | unverified |
| `lib/http/validate.dart:28` `gaiaVgateValidate` | gaiaVgateValidate | post | unverified |
| `lib/http/video.dart:58` `rcmdVideoList` | recommendListWeb | get | unverified |
| `lib/http/video.dart:137` `rcmdVideoListApp` | recommendListApp | get | unverified |
| `lib/http/video.dart:217` `hotVideoList` | hotList | get | unverified |
| `lib/http/video.dart:239` `videoUrl` |  | get | unverified |
| `lib/http/video.dart:375` `videoIntro` | videoIntro | get | unverified |
| `lib/http/video.dart:389` `videoRelation` | videoRelation | get | unverified |
| `lib/http/video.dart:404` `relatedVideoList` | relatedList | get | unverified |
| `lib/http/video.dart:425` `pgcLikeCoinFav` | pgcLikeCoinFav | get | unverified |
| `lib/http/video.dart:440` `coinVideo` | coinVideo | post | unverified |
| `lib/http/video.dart:464` `pgcTriple` | pgcTriple | post | unverified |
| `lib/http/video.dart:489` `ugcTriple` | ugcTriple | post | unverified |
| `lib/http/video.dart:521` `likeVideo` | likeVideo | post | unverified |
| `lib/http/video.dart:538` `dislikeVideo` | dislikeVideo | post | unverified |
| `lib/http/video.dart:561` `feedDislike` | feedDislike | get | unverified |
| `lib/http/video.dart:590` `feedDislikeCancel` | feedDislikeCancel | get | unverified |
| `lib/http/video.dart:625` `replyAdd` | replyAdd | post, put | unverified |
| `lib/http/video.dart:672` `replyDel` | replyDel | delete, post | unverified |
| `lib/http/video.dart:696` `relationMod` | relationMod | post | unverified |
| `lib/http/video.dart:749` `roomEntryAction` | roomEntryAction | post | unverified |
| `lib/http/video.dart:757` `historyReport` | historyReport | post | unverified |
| `lib/http/video.dart:769` `heartBeat` | heartBeat | post | unverified |
| `lib/http/video.dart:796` `medialistHistory` | mediaListHistory | post | unverified |
| `lib/http/video.dart:814` `pgcAdd` | pgcAdd | post | unverified |
| `lib/http/video.dart:828` `pgcDel` | pgcDel | post | unverified |
| `lib/http/video.dart:841` `pgcUpdate` | pgcUpdate | post | unverified |
| `lib/http/video.dart:862` `onlineTotal` | onlineTotal | get | unverified |
| `lib/http/video.dart:879` `aiConclusion` | aiConclusion | get | unverified |
| `lib/http/video.dart:903` `playInfo` | playInfo | get | unverified |
| `lib/http/video.dart:928` `getSubtitles` |  | get | unverified |
| `lib/http/video.dart:947` `getRankVideoList` | getRankApi | get | unverified |
| `lib/http/video.dart:967` `pgcRankList` | pgcRank | get | unverified |
| `lib/http/video.dart:990` `pgcSeasonRankList` | pgcSeasonRank | get | unverified |
| `lib/http/video.dart:1012` `getVideoNoteList` | archiveNoteList | get | unverified |
| `lib/http/video.dart:1035` `popularSeriesList` | popularSeriesList | get | unverified |
| `lib/http/video.dart:1061` `popularSeriesOne` | popularSeriesOne | get | unverified |
| `lib/http/video.dart:1085` `popularPrecious` | popularPrecious | get | unverified |
| `lib/http/video.dart:1110` `tvPlayUrl` | tvPlayUrl | get | unverified |
| `lib/http/video.dart:1140` `videoshot` | videoshot | get | unverified |

## HTTP infrastructure methods

This additional list covers public typed named instance/top-level methods. Factories, getters, operators and private methods are outside this inventory category.

| Source method | Signature | Native verification |
|---|---|---|
| `lib/http/init.dart:260` `get` | `Future<Response> get<T>( String url, { Map<String, dynamic>? queryParameters, Options? options, CancelToken? cancelToken, })` | unverified |
| `lib/http/init.dart:287` `post` | `Future<Response> post<T>( String url, { Object? data, Map<String, dynamic>? queryParameters, Options? options, CancelToken? cancelToken, })` | unverified |
| `lib/http/init.dart:315` `request` | `Future<Response> request<T>( String url, { Map<String, dynamic>? queryParameters, Object? data, Options? options, CancelToken? cancelToken, })` | unverified |
| `lib/http/init.dart:344` `downloadFile` | `Future<Response> downloadFile( String urlPath, String savePath, { CancelToken? cancelToken, })` | unverified |
| `lib/http/loading_state.dart:21` `toast` | `Future<void> toast()` | unverified |
| `lib/http/loading_state.dart:28` `toString` | `String toString()` | unverified |
| `lib/http/loading_state.dart:74` `toString` | `String toString()` | unverified |
| `lib/http/retry_interceptor.dart:14` `onError` | `void onError(DioException err, ErrorInterceptorHandler handler)` | unverified |
| `lib/http/retry_interceptor.dart:82` `copyWith` | `RetryInterceptor copyWith({Dio? client, int? count, int? delay})` | unverified |

## Completion gate

1. Every source route has a native page with preserved arguments and user operations, and unsupported gaps are resolved.
2. Every in-scope README capability has concrete Android behavior evidence, including playback, account, downloads and platform integration.
3. Settings preserve data semantics and drive native feature behavior; compile-only mappings are insufficient.
4. Original HTTP operations used by in-scope flows are implemented with equivalent arguments, signing, identity and failure handling.
5. GitHub Actions provides a successful Android build, relevant unit/instrumentation tests, APK artifact and reproducible source revision.
6. Existing account/settings/offline-data upgrade behavior and release app identity are exercised before declaring parity.
