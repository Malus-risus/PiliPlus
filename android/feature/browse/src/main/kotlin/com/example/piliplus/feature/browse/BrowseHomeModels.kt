package com.example.piliplus.feature.browse

/** Ordinals, labels and initial selection match lib/models/common/home_tab_type.dart. */
enum class BrowseHomeTab(val route: String, val label: String) {
    LIVE("liveHome", "直播"),
    RECOMMEND("home", "推荐"),
    HOT("hot", "热门"),
    RANK("rank", "分区"),
    BANGUMI("bangumi", "番剧"),
    CINEMA("cinema", "影视"),
}

/** The two nullable IDs are deliberately exclusive, as in Flutter RankType. */
enum class BrowseRankTab(val label: String, val rid: Int? = null, val seasonType: Int? = null) {
    ALL("全站", rid = 0),
    ANIME("番剧", seasonType = 1),
    GUOCHUANG("国创", seasonType = 4),
    DOUGA("动画", rid = 1005),
    MUSIC("音乐", rid = 1003),
    DANCE("舞蹈", rid = 1004),
    GAME("游戏", rid = 1008),
    KNOWLEDGE("知识", rid = 1010),
    TECH("科技", rid = 1012),
    SPORTS("运动", rid = 1018),
    CAR("汽车", rid = 1013),
    FOOD("美食", rid = 1020),
    ANIMAL("动物", rid = 1024),
    KICHIKU("鬼畜", rid = 1007),
    FASHION("时尚", rid = 1014),
    ENT("娱乐", rid = 1002),
    CINEPHILE("影视", rid = 1001),
    DOCUMENTARY("记录", seasonType = 3),
    MOVIE("电影", seasonType = 2),
    TV("剧集", seasonType = 5),
    VARIETY("综艺", seasonType = 7);

    val arguments: Map<String, String>
        get() = rid?.let { mapOf("rid" to it.toString()) }
            ?: mapOf("season_type" to requireNotNull(seasonType).toString())
}

enum class BrowseRecommendSource { APP, WEB, DESKTOP }

/** Defaults and preference keys come from storage_pref.dart, not transport defaults. */
data class BrowsePreferences(
    val recommendSource: BrowseRecommendSource = BrowseRecommendSource.APP,
    val homeTabs: List<BrowseHomeTab> = BrowseHomeTab.entries.toList(),
    val showPgcTimeline: Boolean = true,
    val showHotRcmd: Boolean = false,
    val saveLastRecommend: Boolean = true,
    val savedRecommendTip: Boolean = true,
    val recommendCardWidth: Float = 240f,
    val smallCardWidth: Float = 240f,
    val blackMids: Set<Long> = emptySet(),
    val bannedTitle: String = "",
    val bannedZone: String = "",
    val minimumDuration: Long = 0,
    val minimumPlay: Long = 0,
    val minimumLikePercent: Long = 0,
    val exemptFollowed: Boolean = true,
)

/** The host can supply the account's app buvid, which NetworkSession does not expose. */
data class BrowseAccountMetadata(
    val buvid: String = "",
    val mid: Long? = null,
    val loggedIn: Boolean = false,
)

data class BrowseCardMetadata(
    val durationSeconds: Long = 0,
    val ownerName: String = "",
    val ownerMid: Long? = null,
    val views: Long? = null,
    val danmaku: Long? = null,
    val likes: Long? = null,
    val follows: Long? = null,
    val pubdate: Long? = null,
    val badge: String = "",
    val recommendationReason: String = "",
    val followed: Boolean = false,
    val bottomBadge: String = "",
    val alternateCover: String = "",
    val areaName: String = "",
    val watchedText: String = "",
    val progressSeconds: Double? = null,
    val isVertical: Boolean = false,
)

data class BrowseFilter(
    val id: String,
    val label: String,
    val values: Map<String, String>,
)

data class BrowseTimelineDay(
    val date: String,
    val timestamp: Long,
    val dayOfWeek: Int,
    val today: Boolean,
    val episodes: List<BrowseItem>,
) {
    val label: String
        get() = "$date " + if (today) "今天" else
            "周" + listOf("一", "二", "三", "四", "五", "六", "日").getOrElse(dayOfWeek - 1) { "" }
}

/** Follow and timeline requests have independent loading/error/pagination state. */
data class BrowseSection(
    val id: String,
    val title: String = "",
    val items: List<BrowseItem> = emptyList(),
    val filters: List<BrowseFilter> = emptyList(),
    val timeline: List<BrowseTimelineDay> = emptyList(),
    val count: Long? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val page: Int = 1,
    val hasMore: Boolean = false,
    val refreshVersion: Int = 0,
)
