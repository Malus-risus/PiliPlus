# Compose 浏览模块

Flutter 对照版本：`72422c23d816e7d0b227f43f8917b04a1e2c2dd2`。本次只修改 `android/feature/browse/**`，不以路由存在或静态检查代替功能等价验收。

## 接入与兼容

`BrowseScreen`、`BrowseRoutes`、`BrowseScrollAction`、`BrowseAvatarImage` 和 `BiliBrowseDataSource` 保留原有调用方式；新增参数有默认值。

~~~kotlin
BrowseScreen(
    route = route,
    args = arguments,
    navigate = ::navigate,
    api = sharedApi,
    currentMid = currentAccount?.mid,
    showTopBar = false,
)
~~~

省略 `dataSource` 时，由同一个 `sharedApi` 创建 `BiliBrowseDataSource`，复用账号会话、HTTP 客户端和 WBI 密钥缓存，不另建匿名客户端。`home` 默认显示六标签；外层已提供 Home pager 时可传 `showHomeTabs = false`。`rank` 显示完整 RankPage；`zone` 接受互斥的 `rid` / `season_type`。

宿主可通过 `BiliBrowseDataSource` 的默认可选构造参数提供：

- `preferenceProvider`：持久化的推荐来源、主页标签排序/显隐、卡片宽度、时间表、历史推荐及过滤偏好。
- `accountMetadata`：**传入的已绑定会话**所对应账号的独立 app buvid、MID 和登录状态。默认实现只读取该会话的 cookie，不把 buvid3 冒充 app buvid，也不借用另一账号。

当前 `NetworkSession` 不暴露独立 app buvid，既有宿主也没有接入上述偏好/元数据提供器；这些集成需要相应模块负责，不能在本次独占写入范围内修改。`currentMid` 用于主账号追番，并会与实际 main-role 会话核对。

## 六主页与 Rank/Zone

主页顺序、标签和默认选中项：**直播、推荐、热门、分区、番剧、影视**；优先选推荐，否则选已配置列表的第一项。

| 内容 | Flutter 基线请求 |
| --- | --- |
| 推荐 web / desktop | `/x/web-interface/wbi/index/top/feed/rcmd`，WBI；web V8/20 条，desktop V1/30 条及官方网格参数；fresh index 从 0 开始 |
| 推荐 app | `https://app.bilibili.com/x/v2/feed/index`，app 签名及基线设备/播放参数；不读写 app 请求 cookie |
| 热门 | `/x/web-interface/popular`，未签名 `pn`、`ps=20` |
| UGC 排行 | `/x/web-interface/ranking/v2`，WBI `rid`、`type=all` |
| 番剧排行 | `/pgc/web/rank/list`，WBI `day=3`、`season_type=1`，只读 `result.list` |
| 其余 PGC 排行 | `/pgc/season/rank/web/list`，同样签名，读 `data.list` |
| 番剧/影视推荐 | `/pgc/season/index/result`，基线筛选默认值、`pagesize=20`；影视只额外设置 `index_type=102` |
| 追番/追剧 | `/x/space/bangumi/follow/list`，主账号 `vmid`、`type=1/2`、`pn`，不添加虚构的 ps |
| 追番时间表 | `/pgc/web/timeline`，主账号 `types=1/4`、`before=6`、`after=6`，按基线日期槽合并 |
| 直播推荐 / 分区 | `https://api.live.bilibili.com/xlive/app-interface/v2/index/feed` / `second/getList`，app 签名及基线参数 |

全部 21 个分区及 RID / season type 在 `BrowseRankTab` 中定义；Rank/Zone 只有刷新，没有加载更多。各请求在选取参数和请求头前只绑定一次账号；保留基线 User-Agent、Referer、app 指纹头以及账号头覆盖顺序，只有原有每周必看/入站必刷请求发送 Origin。`br,gzip` 响应由浏览 reader 解压。

解析保留视频标识、时长、UP、播放/弹幕/点赞/关注数、日期、推荐原因、关注/付费标签、进度、竖屏参数、PGC 更新文案及直播封面/首帧/分区/观看人数。不提供示例数据；无效响应明确失败。

PGC 点击按基线先读取 `/pgc/view/web/season`，选择指定/上次观看/首个剧集，向宿主传递兼容的 `epId`（同时保留 `epid`）。缺少 UGC cid 时读取 `/x/player/pagelist`；两项请求使用 heartbeat role。封面长按含 200 ms 展开、可选标题、分享/保存；稍后看只在 `/x/v2/history/toview/add` 服务端确认后提示成功。

## 滚动与状态

- 回顶严格使用 **500 ms** `CubicBezierEasing(0.42f, 0f, 0.58f, 1f)`；绝对像素距离 **>= 7 × viewport** 时立即跳转。
- `collectLatest` 立即取消上一次动画；显式 `REFRESH` 不节流，只有已在顶部的 `TOP_OR_REFRESH` 使用基线 500 ms 节流。
- 固定网格用声明的行/头部尺寸计算离屏距离，变高列表仅使用实测尺寸，不估算平均行高。普通手势距离持续跟踪；任意外部变高列表离屏跳转的精确性仍需设备验证。
- 每个 Home / Rank 子页保留自己的滚动状态；直播筛选保留旧列表和顶部模块，并独立刷新分区标签。
- 主页列表按基线保留重复项，空响应不推进页码；推荐保留上次数据和标记。其他既有数据源仍保留原有去重/无进展终止策略。
- 索引、追番和时间表独立取消过期请求、加载和重试；发布的列表、嵌套 JSON 和参数均做防御性快照，UI 使用 `collectAsStateWithLifecycle`。
- 加载骨架、错误插图（基线 SVG 的 VectorDrawable）、可选错误文字和“点击重试”保留在模块内。

## 仍未完成 / 未验证

- 宿主的持久化偏好、独立 app buvid、Root/Home offset/header 集成。
- `pgcIndex`、`liveArea`、`liveFollow`、收藏页子标签的完整导航目标；完整视频弹出菜单、AI/黑名单/不感兴趣操作及直播反馈。
- 此任务以外的搜索、动态、关系、收藏、消息、评论、专栏、订阅等真实读取/写入能力依旧未接入，继续能力门控，不声称成功。
- 真实网络、像素级布局、系统分享/相册权限、设备交互和整体【零体验变更】尚未验收。现有源代码不能作为完整迁移证明。

## 验证

已编写 `BiliBrowseDataSourceTest`、`BrowseParsersTest`、`BrowseViewModelTest`、`BrowseScrollToTopTest`：覆盖六主页/21 分区的请求、签名、角色、头部、解析/错误边界、分页、不可变快照、剧集导航及回顶阈值/时序/立即重复取消。

**没有在本地运行 Gradle、编译、测试、lint、APK 或模拟器。** JVM 测试和 Android 编译必须在 GitHub Actions 验证；不能声称测试已经通过。
