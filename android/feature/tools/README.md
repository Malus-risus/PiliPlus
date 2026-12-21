# Compose 工具模块

本模块包含链接解析、WebView 浏览器、DLNA、弹幕规则、SponsorBlock 和日志的原生源代码。源码存在不代表功能对齐或设备验证已经完成。

## 链接入口

b23.tv、bili2233.cn 及其 www 主机使用同一个现有 WebView 短链接入口。解析结果保留原始地址和 resolveShortLink 参数；解析器本身不发起重定向请求。无协议的短链接补充 HTTPS。实际重定向及后续原生导航仍需验证。

bilibili://livearea 对应的原版直播目录尚未迁移。此链接进入 /unavailable，明确提示“直播目录尚未完成迁移”。直播间链接继续使用 /liveRoom 和 roomId；目录入口不会作为缺少编号的直播间打开。

## 仍未完成

直播目录及真实浏览数据源；AU 音频链接的播放能力；Bubble 页面。AU 链接目前只解析出 oid 和 itemType，当前音频播放入口要求 bvid；Bubble 链接可以解析出页面标识，但没有对应的原生页面。这些均不能记作已恢复的功能。

## 验证

DeepLinkParserTest 包含直播目录缺口提示、直播间编号、两种短链接主机、无协议地址、共享文本、地址保留和主机边界的断言。测试仅已编写，尚未执行。

按用户要求，所有编译、单元测试、lint、APK 和设备测试仅在 GitHub Actions 运行，不在本地执行。
