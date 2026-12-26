package com.example.piliplus.feature.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.data.SettingDescriptor
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.filled.Battery3Bar
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.InvertColors
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pinch
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AirplaneTicket
import androidx.compose.material.icons.outlined.AutofpsSelect
import androidx.compose.material.icons.outlined.BeachAccess
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BorderBottom
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.ChromeReaderMode
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DataThresholding
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DesignServices
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Engineering
import androidx.compose.material.icons.outlined.ExitToApp
import androidx.compose.material.icons.outlined.Expand
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Hd
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardAlt
import androidx.compose.material.icons.outlined.LabelOff
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Message
import androidx.compose.material.icons.outlined.ModeComment
import androidx.compose.material.icons.outlined.MoreTime
import androidx.compose.material.icons.outlined.MotionPhotosAuto
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.MotionPhotosPause
import androidx.compose.material.icons.outlined.Mouse
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.MusicVideo
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.PanToolAlt
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PeopleAlt
import androidx.compose.material.icons.outlined.PermDataSetting
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phonelink
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureInPicture
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Quickreply
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shop
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.StayCurrentLandscape
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapHorizontalCircle
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.TipsAndUpdates
import androidx.compose.material.icons.outlined.Toc
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material.icons.outlined.ViewArray
import androidx.compose.material.icons.outlined.ViewTimeline
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.sharp.FormatListNumberedRtl

// Original community glyphs, subset from the baseline's pinned dependency (see res/raw license).
private val settingsMdiFont = FontFamily(Font(R.font.settings_mdi))
private val settingsCustomFont = FontFamily(Font(com.example.piliplus.core.designsystem.R.font.custom_icon))
private val settingsAwesomeFont = FontFamily(Font(R.font.settings_fa))

@Composable
internal fun SettingsMdiIcon(codePoint: Int, tint: Color = LocalContentColor.current) {
    SettingsFontIcon(String(Character.toChars(codePoint)), settingsMdiFont, tint)
}

@Composable
internal fun SettingsCustomIcon(character: Char, tint: Color = LocalContentColor.current) {
    SettingsFontIcon(character.toString(), settingsCustomFont, tint)
}

@Composable
private fun SettingsFontIcon(text: String, font: FontFamily, tint: Color) {
    Text(text, fontFamily = font, fontSize = 24.sp, color = tint,
        modifier = Modifier.size(24.dp).clearAndSetSemantics {})
}

@Composable
internal fun SettingLeadingIcon(descriptor: SettingDescriptor, tint: Color = LocalContentColor.current) {
    when (descriptor.symbol) {
        "@blackListPage" -> Icon(Icons.Filled.Block, contentDescription = null, tint = tint)
        "buvid" -> SettingsCustomIcon('\uE808', tint)
        "@accountDetails" -> Icon(Icons.Outlined.Flag, contentDescription = null, tint = tint)
        "rcmdSource" -> Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = tint)
        "enableSaveLastData" -> Icon(Icons.Filled.Refresh, contentDescription = null, tint = tint)
        "savedRcmdTip" -> Icon(Icons.Outlined.TipsAndUpdates, contentDescription = null, tint = tint)
        "minLikeRatioForRecommend" -> Icon(Icons.Outlined.Timelapse, contentDescription = null, tint = tint)
        "banWordForRecommend" -> Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = tint)
        "banWordForZone" -> Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = tint)
        "minDurationForRcmd" -> Icon(Icons.Outlined.Timelapse, contentDescription = null, tint = tint)
        "minPlayForRcmd" -> Icon(Icons.Outlined.Timelapse, contentDescription = null, tint = tint)
        "exemptFilterForFollowed" -> Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = tint)
        "applyFilterToRelatedVideos" -> Icon(Icons.Outlined.Explore, contentDescription = null, tint = tint)
        "enableHA" -> Icon(Icons.Outlined.FlashOn, contentDescription = null, tint = tint)
        "p1080" -> Icon(Icons.Outlined.Hd, contentDescription = null, tint = tint)
        "@biliFreeFlow" -> Icon(Icons.Outlined.PermDataSetting, contentDescription = null, tint = tint)
        "CDNService" -> SettingsMdiIcon(0xf1bf8, tint)
        "liveCdnUrl" -> SettingsMdiIcon(0xf1bf8, tint)
        "cdnSpeedTest" -> Icon(Icons.Filled.Speed, contentDescription = null, tint = tint)
        "disableAudioCDN" -> SettingsMdiIcon(0xf0dde, tint)
        "defaultVideoQa" -> Icon(Icons.Outlined.VideoSettings, contentDescription = null, tint = tint)
        "defaultVideoQaCellular" -> Icon(Icons.Outlined.VideoSettings, contentDescription = null, tint = tint)
        "defaultAudioQa" -> Icon(Icons.Outlined.MusicVideo, contentDescription = null, tint = tint)
        "defaultAudioQaCellular" -> Icon(Icons.Outlined.MusicVideo, contentDescription = null, tint = tint)
        "liveQuality" -> Icon(Icons.Outlined.VideoSettings, contentDescription = null, tint = tint)
        "liveQualityCellular" -> Icon(Icons.Outlined.VideoSettings, contentDescription = null, tint = tint)
        "preferCodecs" -> Icon(Icons.Outlined.MovieCreation, contentDescription = null, tint = tint)
        "preferCodecsCellular" -> Icon(Icons.Outlined.MovieCreation, contentDescription = null, tint = tint)
        "audioOutput" -> Icon(Icons.Outlined.Speaker, contentDescription = null, tint = tint)
        "bufferSize" -> Icon(Icons.Outlined.Storage, contentDescription = null, tint = tint)
        "bufferSec" -> Icon(Icons.Filled.AvTimer, contentDescription = null, tint = tint)
        "liveBufferSize" -> Icon(Icons.Outlined.Storage, contentDescription = null, tint = tint)
        "liveBufferSec" -> Icon(Icons.Filled.AvTimer, contentDescription = null, tint = tint)
        "autosync" -> Icon(Icons.Rounded.Sync, contentDescription = null, tint = tint)
        "videoSync" -> Icon(Icons.Outlined.ViewTimeline, contentDescription = null, tint = tint)
        "hardwareDecoding" -> Icon(Icons.Outlined.Memory, contentDescription = null, tint = tint)
        "playSpeedDefault" -> Icon(Icons.Outlined.Speed, contentDescription = null, tint = tint)
        "angleDegrees" -> SettingsMdiIcon(0xf0937, tint)
        "audioNormalization" -> Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = tint)
        "superResolutionType" -> Icon(Icons.Outlined.StayCurrentLandscape, contentDescription = null, tint = tint)
        "autoPlayEnable" -> Icon(Icons.Outlined.MotionPhotosAuto, contentDescription = null, tint = tint)
        "showFsLockBtn" -> Icon(Icons.Outlined.Lock, contentDescription = null, tint = tint)
        "showFsScreenshotBtn" -> Icon(Icons.Outlined.PhotoCamera, contentDescription = null, tint = tint)
        "showBatteryLevel" -> Icon(Icons.Filled.Battery3Bar, contentDescription = null, tint = tint)
        "enableQuickDouble" -> Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = tint)
        "enableSlideVolumeBrightness" -> SettingsMdiIcon(0xf1543, tint)
        "enableScrollVolume" -> Icon(Icons.Outlined.Mouse, contentDescription = null, tint = tint)
        "setSystemBrightness" -> Icon(Icons.Outlined.Brightness6, contentDescription = null, tint = tint)
        "enableSlideFS" -> SettingsMdiIcon(0xf0bbe, tint)
        "preInitPlayer" -> Icon(Icons.Outlined.PlayCircle, contentDescription = null, tint = tint)
        "showSeekPreview" -> Icon(Icons.Outlined.Preview, contentDescription = null, tint = tint)
        "showDmChart" -> Icon(Icons.Filled.ShowChart, contentDescription = null, tint = tint)
        "enableShrinkVideoSize" -> Icon(Icons.Filled.Pinch, contentDescription = null, tint = tint)
        "enableDragSubtitle" -> SettingsMdiIcon(0xf0b90, tint)
        "showRelatedVideo" -> SettingsMdiIcon(0xf1591, tint)
        "alwaysExpandIntroPanel" -> Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = tint)
        "expandIntroPanelH" -> Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = tint)
        "horizontalSeasonPanel" -> Icon(Icons.Sharp.FormatListNumberedRtl, contentDescription = null, tint = tint)
        "horizontalMemberPage" -> Icon(Icons.Outlined.AccountCircle, contentDescription = null, tint = tint)
        "horizontalPreview" -> Icon(Icons.Outlined.Photo, contentDescription = null, tint = tint)
        "showArgueMsg" -> Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = tint)
        "showViewPoints" -> SettingsCustomIcon('\uE81F', tint)
        "continuePlayingPart" -> Icon(Icons.Filled.LocalParking, contentDescription = null, tint = tint)
        "reverseFromFirst" -> SettingsMdiIcon(0xf04ba, tint)
        "playerVolume" -> Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = tint)
        "fastForBackwardDuration" -> Icon(Icons.Outlined.Timelapse, contentDescription = null, tint = tint)
        "useRelativeSlide" -> Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = tint)
        "sliderDuration" -> Icon(Icons.Outlined.Timelapse, contentDescription = null, tint = tint)
        "subtitlePreferenceV2" -> Icon(Icons.Outlined.ClosedCaption, contentDescription = null, tint = tint)
        "keyboardControl" -> Icon(Icons.Outlined.KeyboardAlt, contentDescription = null, tint = tint)
        "autoWearMedal" -> SettingsMdiIcon(0xf1326, tint)
        "superChatType" -> Icon(Icons.Filled.LiveTv, contentDescription = null, tint = tint)
        "enableFullScreenSC" -> Icon(Icons.Filled.OpenInFull, contentDescription = null, tint = tint)
        "enableVerticalExpand" -> Icon(Icons.Outlined.Expand, contentDescription = null, tint = tint)
        "enableAutoEnter" -> Icon(Icons.Outlined.Fullscreen, contentDescription = null, tint = tint)
        "enableAutoExit" -> Icon(Icons.Outlined.FullscreenExit, contentDescription = null, tint = tint)
        "enableLongShowControl" -> Icon(Icons.Outlined.Timer, contentDescription = null, tint = tint)
        "continuePlayInBackground" -> Icon(Icons.Outlined.MotionPhotosPause, contentDescription = null, tint = tint)
        "autoPiP" -> Icon(Icons.Outlined.PictureInPicture, contentDescription = null, tint = tint)
        "pipNoDanmaku" -> SettingsCustomIcon('\uE801', tint)
        "fullScreenGestureReverse" -> Icon(Icons.Filled.SwapVert, contentDescription = null, tint = tint)
        "showFSActionItem" -> SettingsMdiIcon(0xf0b8d, tint)
        "enableOnlineTotal" -> Icon(Icons.Outlined.People, contentDescription = null, tint = tint)
        "fullScreenMode" -> Icon(Icons.Outlined.OpenWith, contentDescription = null, tint = tint)
        "btmProgressBehavior" -> Icon(Icons.Outlined.BorderBottom, contentDescription = null, tint = tint)
        "enableBackgroundPlay" -> Icon(Icons.Outlined.VolumeUp, contentDescription = null, tint = tint)
        "playRepeat" -> Icon(Icons.Filled.Repeat, contentDescription = null, tint = tint)
        "tempPlayerConf" -> Icon(Icons.Outlined.VideoSettings, contentDescription = null, tint = tint)
        "enableShowDanmaku" -> SettingsCustomIcon('\uE803', tint)
        "enableTapDm" -> Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = tint)
        "danmakuLineHeight" -> SettingsCustomIcon('\uE803', tint)
        "showVipDanmaku" -> SettingsMdiIcon(0xf174a, tint)
        "mergeDanmaku" -> Icon(Icons.Filled.Merge, contentDescription = null, tint = tint)
        "showVideoReply" -> SettingsMdiIcon(0xf0189, tint)
        "showBangumiReply" -> SettingsMdiIcon(0xf0189, tint)
        "replyLengthLimit" -> Icon(Icons.Filled.Compress, contentDescription = null, tint = tint)
        "saveReply" -> Icon(Icons.Outlined.Message, contentDescription = null, tint = tint)
        "enableCommAntifraud" -> SettingsCustomIcon('\uE817', tint)
        "biliSendCommAntifraud" -> Text("B", fontFamily = settingsAwesomeFont, fontSize = 22.sp, color = tint,
            modifier = Modifier.size(24.dp).clearAndSetSemantics {})
        "antiGoodsReply" -> SettingsCustomIcon('\uE818', tint)
        "blockReplyAtCount" -> Icon(Icons.Outlined.Pin, contentDescription = null, tint = tint)
        "blockAtOnlyReply" -> Icon(Icons.Filled.AlternateEmail, contentDescription = null, tint = tint)
        "filterIntro" -> Icon(Icons.Filled.Summarize, contentDescription = null, tint = tint)
        "banWordForReply" -> Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = tint)
        "foldDepth" -> Icon(Icons.Filled.Compress, contentDescription = null, tint = tint)
        "enableWordRe" -> Icon(Icons.Outlined.Search, contentDescription = null, tint = tint)
        "defaultShowComment" -> Icon(Icons.Outlined.ModeComment, contentDescription = null, tint = tint)
        "replySortType" -> Icon(Icons.Outlined.Whatshot, contentDescription = null, tint = tint)
        "reply2SortType" -> Icon(Icons.Outlined.SubdirectoryArrowRight, contentDescription = null, tint = tint)
        "checkDynamic" -> Icon(Icons.Filled.NotificationsNone, contentDescription = null, tint = tint)
        "showDynDispute" -> Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = tint)
        "banWordForDyn" -> Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = tint)
        "enableCreateDynAntifraud" -> SettingsCustomIcon('\uE816', tint)
        "antiGoodsDyn" -> SettingsCustomIcon('\uE818', tint)
        "showDynActionBar" -> Icon(Icons.Filled.MoreHoriz, contentDescription = null, tint = tint)
        "defaultDynamicType" -> Icon(Icons.Rounded.DynamicFeed, contentDescription = null, tint = tint)
        "showDynInteraction" -> Icon(Icons.Outlined.Quickreply, contentDescription = null, tint = tint)
        "horizontalScreen" -> Icon(Icons.Outlined.Phonelink, contentDescription = null, tint = tint)
        "useSideBar" -> Icon(Icons.Outlined.ChromeReaderMode, contentDescription = null, tint = tint)
        "hideSideBarLabel" -> Icon(Icons.Outlined.LabelOff, contentDescription = null, tint = tint)
        "appFont" -> Icon(Icons.Filled.TextFields, contentDescription = null, tint = tint)
        "uiScale" -> Icon(Icons.Outlined.ZoomIn, contentDescription = null, tint = tint)
        "mainTabBarView" -> Icon(Icons.Outlined.Home, contentDescription = null, tint = tint)
        "pageTransition" -> Icon(Icons.Filled.Animation, contentDescription = null, tint = tint)
        "optTabletNav" -> Icon(Icons.Filled.AutoFixHigh, contentDescription = null, tint = tint)
        "enableMYBar" -> Icon(Icons.Outlined.DesignServices, contentDescription = null, tint = tint)
        "floatingNavBar" -> SettingsMdiIcon(0xf17db, tint)
        "showMedal" -> SettingsMdiIcon(0xf1326, tint)
        "showDecorate" -> SettingsMdiIcon(0xf05d0, tint)
        "enableEmoteTooltip" -> Icon(Icons.Outlined.EmojiEmotions, contentDescription = null, tint = tint)
        "recommendCardWidth" -> Icon(Icons.Outlined.CalendarViewWeek, contentDescription = null, tint = tint)
        "removeSafeArea" -> Icon(Icons.Outlined.FitScreen, contentDescription = null, tint = tint)
        "darkVideoPage" -> Icon(Icons.Outlined.DarkMode, contentDescription = null, tint = tint)
        "dynamicsWaterfallFlow" -> Icon(Icons.Outlined.ViewArray, contentDescription = null, tint = tint)
        "upPanelPosition" -> Icon(Icons.Outlined.Person, contentDescription = null, tint = tint)
        "dynamicsShowAllFollowedUp" -> Icon(Icons.Outlined.PeopleAlt, contentDescription = null, tint = tint)
        "expandDynLivePanel" -> Icon(Icons.Filled.LiveTv, contentDescription = null, tint = tint)
        "dynamicBadgeMode" -> Icon(Icons.Outlined.MotionPhotosOn, contentDescription = null, tint = tint)
        "msgBadgeMode" -> SettingsMdiIcon(0xf0178, tint)
        "msgUnReadTypeV2" -> SettingsMdiIcon(0xf1a2a, tint)
        "barHideType" -> SettingsMdiIcon(0xf084f, tint)
        "memberTab" -> Icon(Icons.Filled.Tab, contentDescription = null, tint = tint)
        "showMemberShop" -> Icon(Icons.Outlined.Shop, contentDescription = null, tint = tint)
        "hideTopBar" -> Icon(Icons.Outlined.VerticalAlignTop, contentDescription = null, tint = tint)
        "hideBottomBar" -> Icon(Icons.Outlined.VerticalAlignBottom, contentDescription = null, tint = tint)
        "defaultPicQa" -> Icon(Icons.Outlined.Image, contentDescription = null, tint = tint)
        "previewQuality" -> Icon(Icons.Outlined.Image, contentDescription = null, tint = tint)
        "reduceLuxColor" -> Icon(Icons.Outlined.FormatColorFill, contentDescription = null, tint = tint)
        "defaultToastOp" -> Icon(Icons.Outlined.Opacity, contentDescription = null, tint = tint)
        "themeMode" -> Icon(Icons.Outlined.FlashlightOn, contentDescription = null, tint = tint)
        "isPureBlackTheme" -> Icon(Icons.Filled.InvertColors, contentDescription = null, tint = tint)
        "dynamicColor" -> Icon(Icons.Outlined.ColorLens, contentDescription = null, tint = tint)
        "mineTabs" -> Icon(Icons.Outlined.Person, contentDescription = null, tint = tint)
        "defaultHomePage" -> Icon(Icons.Outlined.Home, contentDescription = null, tint = tint)
        "springDescription" -> Icon(Icons.Outlined.ChromeReaderMode, contentDescription = null, tint = tint)
        "tabBarSort" -> Icon(Icons.Outlined.Toc, contentDescription = null, tint = tint)
        "navBarSort" -> Icon(Icons.Outlined.Toc, contentDescription = null, tint = tint)
        "directExitOnBack" -> Icon(Icons.Outlined.ExitToApp, contentDescription = null, tint = tint)
        "displayMode" -> Icon(Icons.Outlined.AutofpsSelect, contentDescription = null, tint = tint)
        "enableDocProvider" -> Icon(Icons.Filled.Storage, contentDescription = null, tint = tint)
        "enableSponsorBlock" -> SettingsCustomIcon('\uE815', tint)
        "pgcSkipType" -> SettingsMdiIcon(0xf01b7, tint)
        "badCertificateCallback" -> Icon(Icons.Filled.Security, contentDescription = null, tint = tint)
        "openInBrowser" -> Icon(Icons.Filled.OpenInBrowser, contentDescription = null, tint = tint)
        "touchSlopH" -> Icon(Icons.Outlined.PanToolAlt, contentDescription = null, tint = tint)
        "refreshDisplacement" -> Icon(Icons.Filled.Height, contentDescription = null, tint = tint)
        "showHotRcmd" -> Icon(Icons.Outlined.LocalFireDepartment, contentDescription = null, tint = tint)
        "searchSuggestion" -> Icon(Icons.Filled.Search, contentDescription = null, tint = tint)
        "recordSearchHistory" -> Icon(Icons.Filled.History, contentDescription = null, tint = tint)
        "enableLivePhoto" -> Icon(Icons.Outlined.Image, contentDescription = null, tint = tint)
        "slideDismissReplyPage" -> SettingsCustomIcon('\uE81E', tint)
        "showPgcTimeline" -> SettingsMdiIcon(0xf15b6, tint)
        "silentDownImg" -> Icon(Icons.Outlined.DownloadForOffline, contentDescription = null, tint = tint)
        "enableImgMenu" -> Icon(Icons.Filled.Menu, contentDescription = null, tint = tint)
        "feedBackEnable" -> Icon(Icons.Outlined.Vibration, contentDescription = null, tint = tint)
        "enableHotKey" -> Icon(Icons.Outlined.DataThresholding, contentDescription = null, tint = tint)
        "enableSearchRcmd" -> Icon(Icons.Outlined.Search, contentDescription = null, tint = tint)
        "enableSearchWord" -> Icon(Icons.Outlined.Whatshot, contentDescription = null, tint = tint)
        "enableQuickFav" -> Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, tint = tint)
        "enableAi" -> Icon(Icons.Outlined.Engineering, contentDescription = null, tint = tint)
        "disableLikeMsg" -> Icon(Icons.Outlined.BeachAccess, contentDescription = null, tint = tint)
        "enableHttp2" -> Icon(Icons.Outlined.SwapHorizontalCircle, contentDescription = null, tint = tint)
        "retryCount" -> Icon(Icons.Filled.Repeat, contentDescription = null, tint = tint)
        "retryDelay" -> Icon(Icons.Outlined.MoreTime, contentDescription = null, tint = tint)
        "enableSystemProxy" -> Icon(Icons.Outlined.AirplaneTicket, contentDescription = null, tint = tint)
        "maxCacheSize" -> Icon(Icons.Outlined.Delete, contentDescription = null, tint = tint)
        "autoUpdate" -> Icon(Icons.Filled.SystemUpdateAlt, contentDescription = null, tint = tint)
    }
}
