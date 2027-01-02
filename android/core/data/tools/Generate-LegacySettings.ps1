param([string]$SourceRevision = '72422c23d816e7d0b227f43f8917b04a1e2c2dd2')

$ErrorActionPreference = 'Stop'
$OutputEncoding = [Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = $OutputEncoding
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../../../..')).Path
function Get-PinnedSource([string]$Path) {
    $lines = & git -C $repo show ($SourceRevision + ':' + $Path)
    if ($LASTEXITCODE -ne 0) { throw ('Cannot read pinned source ' + $Path) }
    return $lines -join "`n"
}
$keySource = Get-PinnedSource 'lib/utils/storage_key.dart'
$prefSource = Get-PinnedSource 'lib/utils/storage_pref.dart'
$keyPattern = '(?m)\b(?<symbol>[A-Za-z_]\w*)\s*=\s*''(?<key>[^'']+)'''
$keys = [Collections.Generic.List[object]]::new()
foreach ($box in @(@('SettingBoxKey', 'SETTING'), @('VideoBoxKey', 'VIDEO'))) {
    $class = [regex]::Match($keySource, '(?s)abstract final class ' + $box[0] + '\s*\{(?<body>.*?)\}')
    foreach ($match in [regex]::Matches($class.Groups['body'].Value, $keyPattern)) {
        $keys.Add([ordered]@{ symbol=$match.Groups['symbol'].Value; key=$match.Groups['key'].Value; box=$box[1]; category='extraSetting'; label=$match.Groups['key'].Value; description=''; kind='JSON'; defaultValue=$null; source='lib/utils/storage_key.dart'; desktopOnly=$false; sourceOrder=[int]::MaxValue; model='NormalModel'; route=$null; needReboot=$false })
    }
}
$keyBySymbol = @{}
foreach ($key in $keys) { $keyBySymbol[$key.symbol] = $key }
$getters = [regex]::Matches($prefSource, 'static\s+(?<type>[A-Za-z_][A-Za-z_0-9<>?, ]*)\s+get\s+(?<name>\w+)')
for ($i=0; $i -lt $getters.Count; $i++) {
    $getter=$getters[$i]
    $end=if ($i+1 -lt $getters.Count) { $getters[$i+1].Index } else { $prefSource.Length }
    $body=$prefSource.Substring($getter.Index, $end-$getter.Index)
    $kind=switch ($getter.Groups['type'].Value.Trim()) { 'bool' {'BOOLEAN'} 'int' {'INTEGER'} 'int?' {'INTEGER'} 'num' {'DECIMAL'} 'double' {'DECIMAL'} 'String' {'TEXT'} default {'JSON'} }
    $default=[regex]::Match($body, 'defaultValue:\s*(?<value>true|false|-?\d+(?:\.\d+)?|''[^'']*'')')
    foreach ($ref in [regex]::Matches($body, '(?:SettingBoxKey|VideoBoxKey)\.(?<symbol>\w+)')) {
        if ($keyBySymbol.ContainsKey($ref.Groups['symbol'].Value)) {
            $key=$keyBySymbol[$ref.Groups['symbol'].Value]
            if ($key.kind -eq 'JSON' -or $key.kind -eq $kind) { $key.kind=$kind }
            if ($default.Success) {
                $value=$default.Groups['value'].Value
                if ($value -eq 'true' -or $value -eq 'false') { $key.defaultValue=[bool]::Parse($value) }
                elseif ($value.StartsWith("'")) { $key.defaultValue=$value.Substring(1,$value.Length-2) }
                else { $key.defaultValue=[double]::Parse($value,[Globalization.CultureInfo]::InvariantCulture) }
            }
        }
    }
}
function Get-ModelBlocks([string]$Source) {
    $start = $Source.IndexOf('List<SettingsModel> get ')
    if ($start -lt 0) { throw 'Cannot find settings model list' }
    $end = $Source.IndexOf("`n];", $start)
    if ($end -lt 0) { throw 'Cannot find settings model list' }
    $list = $Source.Substring($start, $end - $start)
    $pattern = '(?m)^ {2,4}(?:const\s+)?(?<kind>SwitchModel|PopupModel|NormalModel|SplitModel|getBanWordModel|getVideoFilterSelectModel)(?:<[^>]+>)?\s*\('
    foreach ($model in [regex]::Matches($list, $pattern)) {
        $opening = $model.Index + $model.Length - 1
        $depth = 0
        $quote = 0
        $escaped = $false
        $lineComment = $false
        $blockComment = $false
        for ($position = $opening; $position -lt $list.Length; $position++) {
            $character = $list[$position]
            $next = if ($position + 1 -lt $list.Length) { $list[$position + 1] } else { [char]0 }
            if ($lineComment) {
                if ($character -eq "`n") { $lineComment = $false }
            } elseif ($blockComment) {
                if ($character -eq '*' -and $next -eq '/') { $blockComment = $false; $position++ }
            } elseif ($quote -ne 0) {
                if ($escaped) { $escaped = $false }
                elseif ([int]$character -eq 92) { $escaped = $true }
                elseif ([int]$character -eq $quote) { $quote = 0 }
            } elseif ($character -eq '/' -and $next -eq '/') { $lineComment = $true; $position++ }
            elseif ($character -eq '/' -and $next -eq '*') { $blockComment = $true; $position++ }
            elseif ([int]$character -in @(34, 39)) { $quote = [int]$character }
            elseif ($character -eq '(') { $depth++ }
            elseif ($character -eq ')') {
                $depth--
                if ($depth -eq 0) { break }
            }
        }
        if ($depth -ne 0) { throw 'Unclosed settings model' }
        [pscustomobject]@{ Kind=$model.Groups['kind'].Value; Body=$list.Substring($opening, $position - $opening + 1) }
    }
}
$categoryByFile = [ordered]@{privacy_settings='privacySetting';recommend_settings='recommendSetting';video_settings='videoSetting';play_settings='playSetting';dm_settings='dmSetting';reply_settings='replySetting';dyn_settings='dynSetting';style_settings='styleSetting';extra_settings='extraSetting'}
$keyByTitle = @{
 'buvid设置'='buvid';'首页推荐来源'='rcmdSource';'CDN 设置'='CDNService';'直播 CDN 设置'='liveCdnUrl';'默认画质'='defaultVideoQa';'蜂窝网络画质'='defaultVideoQaCellular';'默认音质'='defaultAudioQa';'蜂窝网络音质'='defaultAudioQaCellular';'直播默认画质'='liveQuality';'蜂窝网络直播默认画质'='liveQualityCellular';'首选解码格式'='preferCodecs';'蜂窝网络首选解码格式'='preferCodecsCellular';'音频输出设备'='audioOutput';'缓冲大小'='bufferSize';'缓冲时长'='bufferSec';'直播缓冲大小'='liveBufferSize';'直播缓冲时长'='liveBufferSec';'自动同步'='autosync';'视频同步'='videoSync';'硬解模式'='hardwareDecoding';
 '倍速设置'='playSpeedDefault';'倾斜角度阈值'='angleDegrees';'音量均衡'='audioNormalization';'超分辨率'='superResolutionType';'播放器音量'='playerVolume';'最高音量'='maxVolume';'自动启用字幕'='subtitlePreferenceV2';'全屏 SuperChat 设置'='enableFullScreenSC';'默认全屏方向'='fullScreenMode';'弹幕行高'='danmakuLineHeight';'评论折叠行数'='replyLengthLimit';'屏蔽评论@数量'='blockReplyAtCount';'线程式评论折叠阈值'='foldDepth';
 'App字体设置'='appFont';'界面缩放'='uiScale';'页面过渡动画'='pageTransition';'列表宽度（dp）限制'='recommendCardWidth';'动态未读标记'='dynamicBadgeMode';'消息未读标记'='msgBadgeMode';'消息未读类型'='msgUnReadTypeV2';'用户页默认展示TAB'='memberTab';'深色下图片颜色叠加'='reduceLuxColor';'气泡提示不透明度'='defaultToastOp';'主题模式'='themeMode';'应用主题'='dynamicColor';'我的页卡片'='mineTabs';'滑动动画弹簧参数'='springDescription';'屏幕帧率'='displayMode';
 '横向滑动阈值'='touchSlopH';'刷新指示器高度'='refreshDisplacement';'连接重试次数'='retryCount';'连接重试间隔'='retryDelay';'最大缓存大小'='maxCacheSize'
}
$desktopRows = @('minimizeOnExit','maxVolume','pauseOnMinimize','showWindowTitleBar','showTrayIcon','showRefreshFAB')
foreach ($name in $categoryByFile.Keys) {
    $file = 'lib/pages/setting/models/' + $name + '.dart'
    $order = 0
    foreach ($model in (Get-ModelBlocks (Get-PinnedSource $file))) {
        $body = $model.Body
        # Model titles are strings; matching Text(...) would capture a nested dialog title.
        $title = [regex]::Match($body, '\btitle:\s*''(?<text>(?:\\.|[^''\\])*)''').Groups['text'].Value
        if (-not $title) { throw ('Missing model title in ' + $file) }
        $reference = [regex]::Match($body, '(?:SettingBoxKey|VideoBoxKey)\.(?<symbol>\w+)')
        $symbol = if ($reference.Success) { $reference.Groups['symbol'].Value } else { $keyByTitle[$title] }
        if ($symbol -in $desktopRows -or $title -eq '缓存路径') { continue }
        $sourceOrder = $order
        $order += 1
        if (-not $symbol) {
            if ($title -in @('黑名单管理','了解账号模式','B站定向流量支持')) { continue }
            throw ('Cannot resolve model key: ' + $title)
        }
        if (-not $keyBySymbol.ContainsKey($symbol)) { throw ('Unknown model key: ' + $symbol) }
        $key = $keyBySymbol[$symbol]
        $key.category = $categoryByFile[$name]
        $key.label = if ($model.Kind -eq 'getVideoFilterSelectModel' -and $body -notmatch '\bisFilter:\s*false') { $title + '过滤' } else { $title }
        $key.description = [regex]::Match($body, '\bsubtitle:\s*''(?<text>(?:\\.|[^''\\])*)''').Groups['text'].Value.Replace('\n', "`n")
        $scope = [regex]::Match($body, '\b(?:banScope|filterScope):\s*''(?<text>[^'']*)''').Groups['text'].Value
        if ($scope -and -not $key.description) { $key.description = '作用域: ' + $scope }
        $key.source = $file
        $key.sourceOrder = $sourceOrder
        $key.model = $model.Kind
        $key.needReboot = $body -match '\bneedReboot:\s*true'
        if ($symbol -in @('upPanelPosition','barHideType','defaultHomePage','retryCount','retryDelay')) { $key.needReboot = $true }
        if ($model.Kind -in @('SwitchModel','SplitModel')) { $key.kind = 'BOOLEAN' }
        elseif ($model.Kind -in @('PopupModel','getVideoFilterSelectModel')) { $key.kind = 'INTEGER' }
        elseif ($model.Kind -eq 'getBanWordModel') { $key.kind = 'TEXT' }
        $default = [regex]::Match($body, '\bdefaultVal:\s*(?<value>true|false|PlatformUtils\.isMobile|Platform\.isIOS)')
        if ($default.Success) { $key.defaultValue = $default.Groups['value'].Value -in @('true','PlatformUtils.isMobile') }
        $route = [regex]::Match($body, 'Get\.toNamed\(\s*''/(?<route>[^'']+)''').Groups['route'].Value
        if ($route -eq 'barSetting') { $route += '?key=' + $key.key }
        if ($symbol -eq 'buvid') { $route = 'buvidSetting' }
        elseif ($symbol -eq 'enableFullScreenSC') { $route = 'fullscreenSc' }
        elseif ($symbol -eq 'checkDynamic') { $route = 'dynamicPeriodSetting' }
        elseif ($symbol -eq 'enableSystemProxy') { $route = 'systemProxySetting' }
        elseif ($symbol -eq 'enableQuickFav') { $route = 'quickFavSetting' }
        if ($route) { $key.route = $route }
    }
}
$overrides=@{
 themeMode=@('外观','主题模式','INTEGER',2); dynamicColor=@('外观','动态取色','BOOLEAN',$true); customColor=@('外观','主题颜色','INTEGER',0); isPureBlackTheme=@('外观','纯黑主题','BOOLEAN',$false); textScale=@('外观','字体大小','DECIMAL',1.0); appFontWeightV2=@('外观','字体粗细','INTEGER',3); appFont=@('外观','自定义字体','TEXT',''); uiScale=@('外观','界面缩放','DECIMAL',1.0);
 defaultVideoQa=@('音视频','默认画质','INTEGER',127);defaultVideoQaCellular=@('音视频','蜂窝网络画质','INTEGER',80);defaultAudioQa=@('音视频','默认音质','INTEGER',30251);defaultAudioQaCellular=@('音视频','蜂窝网络音质','INTEGER',30280); liveQuality=@('音视频','直播默认画质','INTEGER',10000); liveQualityCellular=@('音视频','蜂窝网络直播画质','INTEGER',400);preferCodecs=@('音视频','首选解码格式','JSON',@('AVC','AV1'));preferCodecsCellular=@('音视频','蜂窝网络首选解码格式','JSON',@('AVC','AV1'));
 bufferSize=@('音视频','缓冲大小（MB）','DECIMAL',4.0);bufferSec=@('音视频','缓冲时长（秒）','DECIMAL',16.0);liveBufferSize=@('音视频','直播缓冲大小（MB）','DECIMAL',0.0);liveBufferSec=@('音视频','直播缓冲时长（秒）','DECIMAL',0.0);
 playSpeedDefault=@('播放器','默认播放速度','DECIMAL',1.0);longPressSpeedDefault=@('播放器','长按播放速度','DECIMAL',3.0);playRepeat=@('播放器','播放顺序','INTEGER',0);speedsList=@('播放器','倍速列表','JSON',@(0.5,0.75,1.0,1.25,1.5,1.75,2.0,3.0));cacheVideoFit=@('播放器','画面填充模式','INTEGER',1);sliderOffset=@('播放器','滑动快进/快退时长','INTEGER',90);
 danmakuOpacity=@('弹幕','弹幕不透明度','DECIMAL',1.0);danmakuShowArea=@('弹幕','弹幕显示区域','DECIMAL',0.5);danmakuFontScale=@('弹幕','弹幕字体大小','DECIMAL',1.0);danmakuFontScaleFS=@('弹幕','全屏弹幕字体大小','DECIMAL',1.0);danmakuDuration=@('弹幕','滚动弹幕时长（秒）','DECIMAL',7.0);danmakuStaticDuration=@('弹幕','固定弹幕时长（秒）','DECIMAL',4.0);danmakuBlockType=@('弹幕','屏蔽弹幕类型','JSON',@());danmakuWeight=@('弹幕','弹幕智能云屏蔽等级','INTEGER',0);
 subtitlePreferenceV2=@('播放器','字幕选择偏好','INTEGER',0);subtitleBgOpaticy=@('播放器','字幕背景不透明度','DECIMAL',0.5);subtitleFontScale=@('播放器','字幕字体大小','DECIMAL',1.0);subtitleFontScaleFS=@('播放器','全屏字幕字体大小','DECIMAL',1.0);subtitlePaddingH=@('播放器','字幕水平边距','DECIMAL',10.0);subtitlePaddingB=@('播放器','字幕底部边距','DECIMAL',10.0);
 defaultHomePage=@('外观','默认启动页','INTEGER',0);defaultDynamicType=@('动态','动态展示类型','INTEGER',0);replySortType=@('评论','评论展示顺序','INTEGER',0);reply2SortType=@('评论','楼中楼评论展示顺序','INTEGER',1);
 webdavUri=@('WebDAV','服务器地址','TEXT','');webdavUsername=@('WebDAV','用户名','TEXT','');webdavPassword=@('WebDAV','密码','TEXT','');webdavDirectory=@('WebDAV','同步目录','TEXT','/');blockServer=@('空降助手','空降助手服务器','TEXT','https://bsb.prts.cc');blockUserID=@('空降助手','空降助手用户ID','TEXT','');blockSettings=@('空降助手','分段跳过偏好','JSON',@());blockColor=@('空降助手','分段显示颜色','JSON',@());
 systemProxyHost=@('其它','代理主机','TEXT','');systemProxyPort=@('其它','代理端口','INTEGER',7890);maxCacheSize=@('其它','最大缓存大小（字节）','INTEGER',1073741824);downloadPath=@('其它','下载目录','TEXT','');imageSavePath=@('其它','图片保存目录','TEXT','');liveCdnUrl=@('音视频','直播CDN地址','TEXT','');CDNService=@('音视频','视频CDN地址','TEXT','');
 schemeVariant=@('外观','配色方案','INTEGER',0);tabBarSort=@('外观','首页标签页排序','JSON',@());navBarSort=@('外观','导航栏排序','JSON',@());mineTabs=@('外观','我的页卡片','JSON',@());banWordForRecommend=@('推荐','标题关键词过滤','TEXT','');banWordForZone=@('推荐','分区关键词过滤','TEXT','');banWordForReply=@('评论','评论关键词过滤','TEXT','');banWordForDyn=@('动态','动态关键词过滤','TEXT','');
}
$overrides.enableSponsorBlock=@('extraSetting','空降助手','BOOLEAN',$false)
$overrides.tabBarSort=@('styleSetting','首页标签页','JSON',$null)
$overrides.navBarSort=@('styleSetting','Navbar编辑','JSON',$null)
$overrides.pgcSkipType=@('extraSetting','番剧片头/片尾跳过类型','INTEGER',1)
$overrides.dynamicBadgeMode=@('styleSetting','动态未读标记','INTEGER',2)
$overrides.msgBadgeMode=@('styleSetting','消息未读标记','INTEGER',2)
$overrides.upPanelPosition=@('styleSetting','动态页UP主显示位置','INTEGER',1)
$overrides.btmProgressBehavior=@('playSetting','底部进度条展示','INTEGER',0)
$overrides.superChatType=@('playSetting','SuperChat (醒目留言) 显示类型','INTEGER',0)
$overrides.barHideType=@('styleSetting','顶/底栏收起类型','INTEGER',1)
$overrides.rcmdSource=@('recommendSetting','首页推荐来源','INTEGER',-1)
$overrides.superResolutionType=@('playSetting','超分辨率','INTEGER',0)
$overrides.memberTab=@('styleSetting','用户页默认展示TAB','INTEGER',0)
$overrides.reduceLuxColor=@('styleSetting','深色下图片颜色叠加','INTEGER',$null)
$overrides.autosync=@('videoSetting','自动同步','TEXT','30')
$overrides.refreshDisplacement=@('extraSetting','刷新指示器高度','DECIMAL',20.0)
$overrides.systemProxyPort=@('extraSetting','代理端口','TEXT','')
$overrides.mineTabs=@('styleSetting','我的页卡片','JSON',@(0))
$overrides.msgUnReadTypeV2=@('styleSetting','消息未读类型','JSON',@(0,1,2,3,4))
$overrides.springDescription=@('styleSetting','滑动动画弹簧参数','JSON',@(1.0,438.64908449286037,41.88790204786391))
$categoryAliases=@{'外观'='styleSetting';'音视频'='videoSetting';'播放器'='playSetting';'弹幕'='dmSetting';'评论'='replySetting';'推荐'='recommendSetting';'动态'='dynSetting';'隐私'='privacySetting';'其它'='extraSetting';'WebDAV'='webdavSetting';'空降助手'='sponsorBlock'}
$desktop=@('minimizeOnExit','windowSize','windowPosition','isWindowMaximized','showWindowTitleBar','desktopVolume','showTrayIcon','maxVolume','pauseOnMinimize','showRefreshFAB')
foreach ($key in $keys) {
    if ($overrides.ContainsKey($key.key)) {
        $override=$overrides[$key.key]
        if ($key.sourceOrder -eq [int]::MaxValue) { $key.category=$override[0];$key.label=$override[1] }
        $key.kind=$override[2];$key.defaultValue=$override[3]
    }
    if ($categoryAliases.ContainsKey($key.category)) { $key.category=$categoryAliases[$key.category] }
    $key.desktopOnly=$desktop -contains $key.key
    if ($key.kind -eq 'INTEGER' -and $null -ne $key.defaultValue -and $key.defaultValue -is [ValueType] -and $key.defaultValue -isnot [bool]) { $key.defaultValue=[long]$key.defaultValue }
}
$assetDir=Join-Path $repo 'android/core/data/src/main/assets'
New-Item -ItemType Directory -Path $assetDir -Force | Out-Null
$output=Join-Path $assetDir 'legacy_settings.json'
$sponsor=$keyBySymbol['enableSponsorBlock']
if ($sponsor.category -ne 'extraSetting' -or $sponsor.model -ne 'SplitModel' -or $sponsor.sourceOrder -ne 1 -or $sponsor.route -ne 'sponsorBlock') { throw 'SponsorBlock layout mismatch' }
foreach ($symbol in @('tabBarSort','navBarSort')) {
    if ($keyBySymbol[$symbol].route -ne ('barSetting?key=' + $symbol)) { throw 'Bar route mismatch' }
}
$json = ($keys | ConvertTo-Json -Depth 15).Replace("`r`n", "`n") + "`n"
[IO.File]::WriteAllText($output,$json,[Text.UTF8Encoding]::new($false))

$api=Get-PinnedSource 'lib/http/api.dart'
$roleSource=Get-PinnedSource 'lib/utils/accounts/api_type.dart'
$apiMap=@{}
foreach ($match in [regex]::Matches($api,'(?m)^\s*static const(?:\s+String)?\s+(?<name>\w+)\s*=\s*[''"](?<path>[^''"]+)[''"]')) {
    $raw=$match.Groups['path'].Value
    $raw=[regex]::Replace($raw,'\$\{HttpString\.\w+\}','')
    if ($raw -match '^https?://') { $raw=([uri]$raw).AbsolutePath }
    $apiMap[$match.Groups['name'].Value]=$raw
}
for ($pass=0; $pass -lt 5; $pass++) {
    foreach ($name in @($apiMap.Keys)) {
        $resolved=$apiMap[$name]
        foreach ($constant in @($apiMap.Keys | Sort-Object Length -Descending)) { $resolved=$resolved.Replace(('$'+$constant),$apiMap[$constant]) }
        $apiMap[$name]=$resolved
    }
}
$builder=[Text.StringBuilder]::new()
[void]$builder.AppendLine('package com.example.piliplus.core.data')
[void]$builder.AppendLine('')
[void]$builder.AppendLine('import okhttp3.HttpUrl.Companion.toHttpUrlOrNull')
[void]$builder.AppendLine('')
[void]$builder.AppendLine('/** Generated from the pinned Flutter account API role map. */')
[void]$builder.AppendLine('private val rolePaths: Map<AccountRole, Set<String>> = mapOf(')
foreach ($role in @('heartbeat','recommend','video')) {
    $block=[regex]::Match($roleSource,'(?s)AccountType\.'+$role+':\s*\{(?<body>.*?)\}')
    $body=[regex]::Replace($block.Groups['body'].Value,'(?m)//.*$','')
    $paths=[Collections.Generic.List[string]]::new()
    foreach($ref in [regex]::Matches($body,'Api\.(?<name>\w+)')) {
        $name=$ref.Groups['name'].Value
        if (-not $apiMap.ContainsKey($name)) { throw ('Cannot resolve role API constant '+$name) }
        if ($apiMap[$name].Contains('$')) { throw ('Unresolved interpolation in '+$name) }
        $paths.Add($apiMap[$name])
    }
    [void]$builder.AppendLine('    AccountRole.'+$role.ToUpperInvariant()+' to setOf(')
    foreach($entry in ($paths | Sort-Object -Unique)) { [void]$builder.AppendLine('        "'+$entry.Replace('\','\\').Replace('"','\"')+'",') }
    [void]$builder.AppendLine('    ),')
}
[void]$builder.AppendLine(')')
[void]$builder.AppendLine('')
[void]$builder.AppendLine('internal fun roleForUrl(url: String): AccountRole {')
[void]$builder.AppendLine('    val path = url.toHttpUrlOrNull()?.encodedPath ?: return AccountRole.MAIN')
[void]$builder.AppendLine('    return rolePaths.entries.firstOrNull { path in it.value }?.key ?: AccountRole.MAIN')
[void]$builder.AppendLine('}')
$roleFile=Join-Path $repo 'android/core/data/src/main/java/com/example/piliplus/core/data/RoleEndpointPaths.kt'
[IO.File]::WriteAllText($roleFile,$builder.ToString().Replace("`r`n", "`n"),[Text.UTF8Encoding]::new($false))
Write-Output ('Generated '+$keys.Count+' setting descriptors and account role paths from source.')
