$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../../../..')).Path
$keySource = Get-Content -LiteralPath (Join-Path $repo 'lib/utils/storage_key.dart') -Raw -Encoding UTF8
$prefSource = Get-Content -LiteralPath (Join-Path $repo 'lib/utils/storage_pref.dart') -Raw -Encoding UTF8
$keyPattern = '(?m)\b(?<symbol>[A-Za-z_]\w*)\s*=\s*''(?<key>[^'']+)'''
$keys = [Collections.Generic.List[object]]::new()
foreach ($box in @(@('SettingBoxKey', 'SETTING'), @('VideoBoxKey', 'VIDEO'))) {
    $class = [regex]::Match($keySource, '(?s)abstract final class ' + $box[0] + '\s*\{(?<body>.*?)\}')
    foreach ($match in [regex]::Matches($class.Groups['body'].Value, $keyPattern)) {
        $keys.Add([ordered]@{ symbol=$match.Groups['symbol'].Value; key=$match.Groups['key'].Value; box=$box[1]; category='其它'; label=$match.Groups['key'].Value; description=''; kind='JSON'; defaultValue=$null; source='lib/utils/storage_key.dart'; desktopOnly=$false })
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
$categoryByFile=@{style_settings='外观';video_settings='音视频';play_settings='播放器';dm_settings='弹幕';reply_settings='评论';recommend_settings='推荐';dyn_settings='动态';privacy_settings='隐私';extra_settings='其它';font_setting='外观';fullscreen_sc='播放器';webdav='WebDAV';sponsor_block='空降助手'}
$settingFiles = & rg --files (Join-Path $repo 'lib/pages/setting') -g '*.dart'
foreach ($file in $settingFiles) {
    $source=Get-Content -LiteralPath $file -Raw -Encoding UTF8
    $titles=[regex]::Matches($source, 'title:\s*(?:const\s+Text\s*\()?''(?<title>[^'']+)''')
    for ($i=0;$i -lt $titles.Count;$i++) {
        $title=$titles[$i]
        $end=if ($i+1 -lt $titles.Count) { $titles[$i+1].Index } else { $source.Length }
        $body=$source.Substring($title.Index, $end-$title.Index)
        $description=[regex]::Match($body,'subtitle:\s*''(?<text>[^'']*)''').Groups['text'].Value
        foreach ($ref in [regex]::Matches($body,'(?:setKey|key):\s*(?:SettingBoxKey|VideoBoxKey)\.(?<symbol>\w+)')) {
            if ($keyBySymbol.ContainsKey($ref.Groups['symbol'].Value)) {
                $key=$keyBySymbol[$ref.Groups['symbol'].Value]
                $key.label=$title.Groups['title'].Value
                $key.description=$description
                $name=[IO.Path]::GetFileNameWithoutExtension($file)
                if ($categoryByFile.ContainsKey($name)) { $key.category=$categoryByFile[$name] }
                $key.source=$file.Substring($repo.Length+1).Replace('\','/')
                if ($body -match 'setKey:') { $key.kind='BOOLEAN' }
            }
        }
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
$desktop=@('minimizeOnExit','windowSize','windowPosition','isWindowMaximized','showWindowTitleBar','desktopVolume','showTrayIcon','maxVolume','pauseOnMinimize','keyboardControl','audioOutput')
foreach ($key in $keys) {
    if ($overrides.ContainsKey($key.key)) { $override=$overrides[$key.key];$key.category=$override[0];$key.label=$override[1];$key.kind=$override[2];$key.defaultValue=$override[3] }
    $key.desktopOnly=$desktop -contains $key.key
    if ($key.kind -eq 'INTEGER' -and $null -ne $key.defaultValue -and $key.defaultValue -is [ValueType] -and $key.defaultValue -isnot [bool]) { $key.defaultValue=[long]$key.defaultValue }
}
$assetDir=Join-Path $repo 'android/core/data/src/main/assets'
New-Item -ItemType Directory -Path $assetDir -Force | Out-Null
$output=Join-Path $assetDir 'legacy_settings.json'
$keys | ConvertTo-Json -Depth 15 | Set-Content -LiteralPath $output -Encoding UTF8

$api=Get-Content -LiteralPath (Join-Path $repo 'lib/http/api.dart') -Raw -Encoding UTF8
$roleSource=Get-Content -LiteralPath (Join-Path $repo 'lib/utils/accounts/api_type.dart') -Raw -Encoding UTF8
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
[IO.File]::WriteAllText($roleFile,$builder.ToString(),[Text.UTF8Encoding]::new($false))
Write-Output ('Generated '+$keys.Count+' setting descriptors and account role paths from source.')
