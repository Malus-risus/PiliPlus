package com.example.piliplus.feature.browse

import java.time.LocalDateTime
import java.time.ZoneId
import com.example.piliplus.core.network.ApiException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class BrowseParsersTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test fun videoKeepsIdentifiersAndRemovesSearchMarkup() {
        val video = BrowseParsers.video(json("""
            {"aid":123,"bvid":"BV1234567890","title":"<em class=\"keyword\">Compose</em> &amp; Android",
             "pic":"//i0.hdslb.com/cover.jpg","owner":{"mid":42,"name":"UP"},
             "stat":{"view":12000},"cid":456}
        """))
        assertEquals("Compose & Android", video.title)
        assertEquals("video", video.destination)
        assertEquals("BV1234567890", video.arguments["bvid"])
        assertEquals("123", video.arguments["aid"])
        assertEquals("456", video.arguments["cid"])
        assertEquals("https://i0.hdslb.com/cover.jpg", video.cover)
        assertTrue(video.subtitle.contains("UP"))
    }

    @Test fun videoWithoutPlayableIdentifierDoesNotInventADestination() {
        val video = BrowseParsers.video(json("""{"title":"已失效","pic":""}"""))
        assertNull(video.destination)
        assertEquals("已失效", video.title)
    }

    @Test fun searchGroupsKeepBaselineOrderAndRespectBlockedUsers() {
        val page = searchResultPage(json("""
            {"numResults":103,"result":[
              {"result_type":"media_ft","data":[{"season_id":9}]},
              {"result_type":"bili_user","data":[{"mid":42},{"mid":43,"res":[{"aid":8,"duration":"01:02"}]}]},
              {"result_type":"activity","data":[{"id":11,"url":"https://live.bilibili.com/123"}]},
              {"result_type":"media_bangumi","data":[{"season_id":10}]},
              {"result_type":"esports","data":[{"contest":[{"ID":21,"homeTeam":{"title":"A"},"awayTeam":{"title":"B"},
                 "homeScore":2,"awayScore":1,"contestStatus":2,"liveRoom":15}]}]},
              {"result_type":"video","data":[{"aid":1,"mid":42},{"aid":2,"mid":43}]}
            ]}
        """), "all", setOf(42L))
        assertEquals(103, page.totalResults)
        assertEquals("2", page.items.single().arguments["aid"])
        assertEquals(listOf("esports", "activity", "bili_user", "media"), page.sections.map { it.id })
        val match = page.sections[0].items.single()
        assertEquals("21", match.arguments["cid"])
        val contest = parseSearchContest(match.raw)
        assertEquals("A", contest.homeTeam?.title)
        assertEquals("B", contest.awayTeam?.title)
        assertEquals("2 : 1", matchScoreText(contest))
        assertEquals("15", matchLiveDestination(contest)?.second?.get("roomId"))
        val activity = page.sections[1].items.single()
        assertEquals("liveRoom", activity.destination)
        assertEquals("123", activity.arguments["roomId"])
        val user = page.sections[2].items.single()
        assertEquals("43", user.arguments["mid"])
        assertEquals(62L, searchItem(user.raw.list("res").single(), "video").metadata.durationSeconds)
        assertEquals(listOf("9", "10"), page.sections[3].items.map { it.arguments["seasonId"] })
    }

    @Test fun searchArticleUsesFirstImageAndLiveExcludesBlockedStreamers() {
        val article = searchItem(json("""
            {"id":3,"dyn_id_str":"9007199254740993","title":"<em>标题</em>","banner_url":"//example.org/banner","image_urls":["//example.org/article"]}
        """), "article")
        assertEquals("标题", article.title)
        assertEquals("https://example.org/article", article.cover)
        assertEquals("3", article.arguments["id"])
        assertEquals("read", article.arguments["type"])
        assertEquals("", searchItem(json("""{"id":4,"banner_url":"//example.org/banner"}"""), "article").cover)
        val live = searchResultPage(json("""
            {"result":[{"uid":7,"roomid":1},{"uid":8,"roomid":2,"online":12000,"cate_name":"<em>游戏</em>"}]}
        """), "live_room", setOf(7L)).items.single()
        assertEquals("2", live.arguments["roomId"])
        assertEquals("游戏", live.metadata.areaName)
        assertEquals(12000L, live.metadata.views)
    }

    @Test fun allSearchGroupsKeepTheirOwnDestinationTypes() {
        val result = BrowseParsers.searchResults(json("""
            {"result":[
              {"result_type":"video","data":[{"aid":123,"bvid":"BV1234567890","title":"视频"}]},
              {"result_type":"bili_user","data":[{"mid":42,"uname":"用户","upic":"//i0.hdslb.com/avatar.jpg"}]},
              {"result_type":"media_bangumi","data":[{"season_id":10,"title":"番剧","ep_id":11}]}
            ]}
        """), "all")
        assertEquals(listOf(BrowseKind.Video, BrowseKind.Member, BrowseKind.Season), result.map { it.kind })
        assertEquals("42", result[1].arguments["mid"])
        assertEquals("10", result[2].arguments["seasonId"])
        assertEquals("11", result[2].arguments["epid"])
    }

    @Test fun dynamicReadsOpusPicturesAndRepostedText() {
        val item = BrowseParsers.dynamic(json("""
            {"id_str":"100","modules":{
              "module_author":{"name":"UP","mid":42,"face":"//i0.hdslb.com/avatar.jpg"},
              "module_dynamic":{"major":{"opus":{"summary":{"text":"长文摘要"},"pics":[{"url":"http://i0.hdslb.com/image.jpg"}]}}}
            },"orig":{"id_str":"99","modules":{"module_dynamic":{"desc":{"text":"原动态"}}}}}
        """))
        assertEquals("UP", item.title)
        assertEquals("100", item.arguments["id"])
        assertEquals("dynamicDetail", item.destination)
        assertTrue(item.content.contains("长文摘要"))
        assertTrue(item.content.contains("原动态"))
        assertEquals(listOf("https://i0.hdslb.com/image.jpg"), item.pictures)
    }

    @Test fun replyPreservesThreadContext() {
        val item = BrowseParsers.reply(json("""
            {"rpid_str":"999","member":{"mid":"42","uname":"评论者","avatar":"//i0.hdslb.com/a.jpg"},
             "content":{"message":"回复内容","pictures":[{"img_src":"https://i0.hdslb.com/p.jpg"}]},
             "like":3,"rcount":2}
        """), mapOf("oid" to "123", "type" to "1"))
        assertEquals("回复内容", item.content)
        assertEquals("123", item.arguments["oid"])
        assertEquals("1", item.arguments["type"])
        assertEquals("999", item.arguments["root"])
        assertEquals(1, item.pictures.size)
    }

    @Test fun chatDecodesTextWithoutDisplayingTheJsonEnvelope() {
        val item = BrowseParsers.chat(json("""
            {"msg_type":1,"sender_uid":42,"msg_key":"5","content":"{\"content\":\"你好\"}"}
        """), 42L)
        assertEquals("我", item.title)
        assertEquals("你好", item.content)
        assertEquals("5", item.id)
    }

    @Test fun cursorUsesServerOffsetEvenForASparsePage() {
        val result = BrowsePaging.page(
            json("""{"has_more":true,"offset":"next-opaque-token"}"""),
            listOf(BrowseItem("a", "一条动态", kind = BrowseKind.Dynamic)),
            pageNumber = 1,
        )
        assertTrue(result.hasMore)
        assertEquals("next-opaque-token", result.cursor["offset"])
    }

    @Test fun unchangedCursorCannotKeepPaginationAlive() {
        val result = BrowsePaging.page(
            json("""{"has_more":true,"offset":"same"}"""), emptyList(), pageNumber = 2,
            previousCursor = mapOf("offset" to "same"),
        )
        assertFalse(result.hasMore)
    }

    @Test fun historyCursorPreservesBothClockAndObjectBoundary() {
        val result = BrowsePaging.page(
            json("""{"cursor":{"max":123,"view_at":1700000000,"business":"archive"},"count":100}"""),
            listOf(BrowseItem("a", "视频")), pageNumber = 1,
        )
        assertEquals("123", result.cursor["max"])
        assertEquals("1700000000", result.cursor["view_at"])
        assertEquals("archive", result.cursor["business"])
    }

    @Test fun explicitServerEndWinsOverAFullPage() {
        val result = BrowsePaging.page(
            json("""{"cursor":{"is_end":true},"has_more":true}"""),
            (1..20).map { BrowseItem(it.toString(), "视频") }, pageNumber = 1,
        )
        assertFalse(result.hasMore)
    }

    @Test fun fixedRankingCannotAccidentallyPaginate() {
        val result = BrowsePaging.page(json("""{"count":1000}"""),
            (1..100).map { BrowseItem(it.toString(), "视频") }, pageNumber = 1, paged = false)
        assertFalse(result.hasMore)
    }

    @Test fun homeTabLabelsOrdinalsAndInitialSelectionMatchTheFlutterBaseline() {
        val tabs = BrowseHomeTab.entries.toList()
        assertEquals(listOf("直播", "推荐", "热门", "分区", "番剧", "影视"), tabs.map { it.label })
        assertEquals(listOf(0, 1, 2, 3, 4, 5), tabs.map { it.ordinal })
        assertEquals(1, browseInitialHomeTab(tabs, emptyMap()))
        assertEquals(0, browseInitialHomeTab(listOf(BrowseHomeTab.CINEMA, BrowseHomeTab.HOT), emptyMap()))
        assertEquals(0, browseInitialHomeTab(tabs, mapOf("homeTab" to "live")))
        assertEquals(5, browseInitialHomeTab(tabs, mapOf("tab" to "cinema")))
        assertEquals(BrowseRecommendSource.APP, BrowsePreferences().recommendSource)
        assertTrue(BrowsePreferences().showPgcTimeline)
        assertTrue(BrowsePreferences().saveLastRecommend)
        assertFalse(BrowsePreferences().showHotRcmd)
        assertEquals("liveHome", BrowseRoutes.normalize("/live"))
        assertEquals("home", BrowseRoutes.normalize("/rcmd"))
        assertEquals("popularWeekly", BrowseRoutes.normalize("/popularSeries"))
        assertTrue(tabs.all { BrowseRoutes.normalize(it.route) in BrowseRoutes.supported })
    }

    @Test fun everyRankCategoryHasTheExactLabelAndOneBaselineIdentifier() {
        assertEquals(listOf(
            "全站", "番剧", "国创", "动画", "音乐", "舞蹈", "游戏", "知识", "科技", "运动", "汽车",
            "美食", "动物", "鬼畜", "时尚", "娱乐", "影视", "记录", "电影", "剧集", "综艺",
        ), BrowseRankTab.entries.map { it.label })
        assertEquals(listOf(0, 1005, 1003, 1004, 1008, 1010, 1012, 1018, 1013, 1020, 1024, 1007, 1014, 1002, 1001),
            BrowseRankTab.entries.mapNotNull { it.rid })
        assertEquals(listOf(1, 4, 3, 2, 5, 7), BrowseRankTab.entries.mapNotNull { it.seasonType })
        assertTrue(BrowseRankTab.entries.all { (it.rid == null) != (it.seasonType == null) })
        assertEquals(3, browseInitialRankTab(mapOf("rid" to "1005")))
        assertEquals(2, browseInitialRankTab(mapOf("season_type" to "4")))
        assertEquals(0, browseInitialRankTab(emptyMap()))
    }

    @Test fun webRecommendationKeepsStatsReasonFollowStatusDurationDateAndRawMetadata() {
        val data = json("""{"item":[
            {"goto":"av","id":123,"bvid":"BV123","cid":456,"title":"推荐",
             "pic":"//i0.hdslb.com/a.jpg","duration":901,"pubdate":1700000000,
             "is_followed":1,"rcmd_reason":{"content":"精彩推荐"},
             "owner":{"mid":42,"name":"UP"},"stat":{"view":20000,"danmaku":123,"like":100}},
            {"goto":"live","title":"直播"},
            {"goto":"ad","title":"广告"}
        ]}""")
        val item = BrowseParsers.recommendWeb(data, BrowsePreferences()).single()
        assertEquals("123", item.arguments["aid"])
        assertEquals("456", item.arguments["cid"])
        assertEquals("https://i0.hdslb.com/a.jpg", item.cover)
        assertEquals(901L, item.metadata.durationSeconds)
        assertEquals(1700000000L, item.metadata.pubdate)
        assertEquals(20000L, item.metadata.views)
        assertEquals(123L, item.metadata.danmaku)
        assertEquals(42L, item.metadata.ownerMid)
        assertEquals("精彩推荐", item.metadata.recommendationReason)
        assertTrue(item.metadata.followed)
        assertEquals(data.list("item").first(), item.raw)
    }

    @Test fun webRecommendationFiltersBlockedOwnersAndHonorsFollowedExemption() {
        val data = json("""{"item":[
            {"goto":"av","id":1,"title":"屏蔽标题","duration":5,"is_followed":1,
             "owner":{"mid":42},"stat":{"view":1,"like":0}},
            {"goto":"av","id":2,"title":"屏蔽标题","duration":5,
             "owner":{"mid":43},"stat":{"view":1,"like":0}},
            {"goto":"av","id":3,"title":"正常","owner":{"mid":44},"stat":{}}
        ]}""")
        val preferences = BrowsePreferences(blackMids = setOf(44), bannedTitle = "屏蔽",
            minimumDuration = 10, minimumPlay = 100, minimumLikePercent = 10)
        assertEquals(listOf("1"), BrowseParsers.recommendWeb(data, preferences).map { it.arguments["aid"] })
        assertTrue(BrowseParsers.recommendWeb(data, preferences.copy(exemptFollowed = false)).isEmpty())
    }

    @Test fun appRecommendationParsesPlayerArgsNumericTextAndGeneratedBvid() {
        val data = json("""{"items":[
            {"card_goto":"av","can_play":1,"param":"170001","title":"App推荐",
             "cover":"http://i0.hdslb.com/a.jpg","cover_right_text":"99:99",
             "cover_left_text_1":"1.2万播放","cover_left_text_2":"321弹幕","rcmd_reason":"2.3万点赞",
             "args":{"up_id":42,"up_name":"UP","tname":"动画"},
             "player_args":{"aid":170001,"cid":456,"duration":62},"talk_back":"原始无障碍说明"}
        ]}""")
        val item = BrowseParsers.recommendApp(data, BrowsePreferences()).single()
        assertEquals("BV17x411w7KC", item.arguments["bvid"])
        assertEquals("170001", item.arguments["aid"])
        assertEquals("456", item.arguments["cid"])
        assertEquals(62L, item.metadata.durationSeconds)
        assertEquals(12000L, item.metadata.views)
        assertEquals(321L, item.metadata.danmaku)
        assertEquals(23000L, item.metadata.likes)
        assertEquals("UP", item.metadata.ownerName)
        assertEquals("2.3万点赞", item.metadata.recommendationReason)
        assertEquals("原始无障碍说明", item.raw.str("talk_back"))
    }

    @Test fun appRecommendationDropsPromotionsUnplayableBlockedAndBannedZoneCards() {
        val entries = listOf(
            """{"card_goto":"ad_av","can_play":1}""",
            """{"card_goto":"ad_web_s","can_play":1}""",
            """{"card_goto":"av","can_play":1,"ad_info":{}}""",
            """{"card_goto":"av","can_play":0}""",
            """{"card_goto":"av","can_play":"1"}""",
            """{"card_goto":"av","can_play":1,"args":{"up_id":42}}""",
            """{"card_goto":"av","can_play":1,"args":{"tname":"娱乐"}}""",
        )
        val data = json("""{"items":[""" + entries.joinToString(",") + "]}")
        assertTrue(BrowseParsers.recommendApp(data, BrowsePreferences(blackMids = setOf(42), bannedZone = "娱乐")).isEmpty())
    }

    @Test fun appRecommendationUsesFollowTagsAndSuppressesTheVerticalReason() {
        for ((reason, followed) in listOf("已关注" to true, "新关注" to true, "竖屏" to false)) {
            val item = BrowseParsers.recommendApp(json("""{"items":[
                {"card_goto":"av","can_play":1,"param":"170001","title":"视频","rcmd_reason":"$reason"}
            ]}"""), BrowsePreferences()).single()
            assertEquals(followed, item.metadata.followed)
            assertEquals("", item.metadata.recommendationReason)
        }
    }

    @Test fun appBangumiAndPictureCardsRetainTheirDifferentDestinationsAndBadges() {
        val items = BrowseParsers.recommendApp(json("""{"items":[
            {"card_goto":"bangumi","can_play":1,"param":"321","title":"番剧","cover_right_text":"会员",
             "args":{"up_id":42},"desc_button":{"text":"番剧频道"}},
            {"card_goto":"picture","can_play":1,"param":"987","title":"动态",
             "uri":"bilibili://opus/987","desc_button":{"text":"动态作者"}}
        ]}"""), BrowsePreferences())
        assertEquals("video", items[0].destination)
        assertEquals(mapOf("epid" to "321"), items[0].arguments)
        assertEquals("会员", items[0].metadata.badge)
        assertEquals("番剧频道", items[0].metadata.ownerName)
        assertEquals("dynamicDetail", items[1].destination)
        assertEquals("987", items[1].arguments["id"])
        assertEquals("动态作者", items[1].metadata.ownerName)
    }

    @Test fun hotAndRankFilterTitlesLikeRatioOwnersAndZonesButNotDuration() {
        val data = json("""{"list":[
            {"aid":1,"title":"正常短视频","duration":2,"owner":{"mid":1},"stat":{"view":100,"like":20}},
            {"aid":2,"title":"坏标题","owner":{"mid":2},"stat":{"view":100,"like":20}},
            {"aid":3,"title":"低播放","owner":{"mid":3},"stat":{"view":5,"like":1}},
            {"aid":4,"title":"低点赞","owner":{"mid":4},"stat":{"view":100,"like":1}},
            {"aid":5,"title":"拉黑","owner":{"mid":5},"stat":{}},
            {"aid":6,"title":"分区","tname":"娱乐","owner":{"mid":6},"stat":{}}
        ]}""")
        val items = BrowseParsers.hotVideos(data, BrowsePreferences(
            blackMids = setOf(5), bannedTitle = "坏", bannedZone = "娱乐",
            minimumDuration = 10, minimumPlay = 10, minimumLikePercent = 10,
        ))
        assertEquals(listOf("1"), items.map { it.arguments["aid"] })
        assertEquals(2L, items.single().metadata.durationSeconds)
    }

    @Test fun horizontalVideoKeepsChargingCooperationAndPgcBadgesAndRedirects() {
        val entries = listOf(
            """{"aid":1,"title":"充电","charging_pay":{"level":1},"owner":{},"stat":{}}""",
            """{"aid":2,"title":"合作","rights":{"is_cooperation":1},"owner":{},"stat":{}}""",
            """{"aid":3,"title":"番剧","pgc_label":"会员","redirect_url":"https://www.bilibili.com/bangumi/play/ep321","owner":{},"stat":{}}""",
        )
        val items = BrowseParsers.hotVideos(json("""{"list":[""" + entries.joinToString(",") + "]}"), BrowsePreferences())
        assertEquals(listOf("充电专属", "合作", "会员"), items.map { it.metadata.badge })
        assertEquals("321", items.last().arguments["epid"])
    }

    @Test fun pgcRankMapsUrlEpisodeLabelPlayAndFollowStatsWithoutInventingATap() {
        val items = BrowseParsers.pgcRank(json("""{"list":[
            {"title":"番剧排行","cover":"//i0.hdslb.com/a.jpg","new_ep":{"index_show":"更新至第5话"},
             "stat":{"view":12345,"follow":456},"url":"https://www.bilibili.com/bangumi/play/ss123"},
            {"title":"无链接","stat":{"view":1,"follow":2}}
        ]}"""))
        assertEquals(BrowseKind.Season, items.first().kind)
        assertEquals("123", items.first().arguments["seasonId"])
        assertEquals("更新至第5话", items.first().subtitle)
        assertEquals(12345L, items.first().metadata.views)
        assertEquals(456L, items.first().metadata.follows)
        assertNull(items.last().destination)
        assertTrue(BrowseParsers.pgcRank(null).isEmpty())
    }

    @Test fun pgcIndexKeepsPosterBadgeOrderTextAndSeasonDestination() {
        val item = BrowseParsers.pgcIndex(json("""{"list":[
            {"season_id":123,"title":"推荐番剧","cover":"http://i0.hdslb.com/a.jpg",
             "badge":"会员","index_show":"全12话","order":"9.8分"}
        ]}""")).single()
        assertEquals("123", item.arguments["seasonId"])
        assertEquals("全12话", item.subtitle)
        assertEquals("会员", item.metadata.badge)
        assertEquals("9.8分", item.metadata.bottomBadge)
        assertEquals("https://i0.hdslb.com/a.jpg", item.cover)
    }

    @Test fun liveIndexSeparatesTopModulesIgnoresBannersAndFiltersOnlyRoomOwners() {
        val data = json("""{"has_more":1,"card_list":[
            {"card_type":"banner_v2","card_data":{}},
            {"card_type":"my_idol_v1","card_data":{"my_idol_v1":{"extra_info":{"total_count":2},
             "list":[{"roomid":1,"uid":42,"uname":"关注主播","face":"//i0.hdslb.com/f.jpg"}]}}},
            {"card_type":"area_entrance_v3","card_data":{"area_entrance_v3":{
             "list":[{"title":"英雄联盟","area_v2_id":86,"area_v2_parent_id":2}]}}},
            {"card_type":"small_card_v1","card_data":{"small_card_v1":{"roomid":2,"uid":43,
             "uname":"主播","title":"直播标题","cover":"//i0.hdslb.com/c.jpg","system_cover":"http://i0.hdslb.com/s.jpg",
             "area_name":"游戏","watched_show":{"text_large":"1.2万人看过"}}}},
            {"card_type":"small_card_v1","card_data":{"small_card_v1":{"roomid":3,"uid":42,"title":"拉黑主播"}}}
        ]}""")
        val page = BrowseParsers.liveIndex(data, BrowsePreferences(blackMids = setOf(42)), 1)
        assertEquals(listOf("2"), page.items.map { it.id })
        assertTrue(page.hasMore)
        val item = page.items.single()
        assertEquals("live", item.destination)
        assertEquals("2", item.arguments["roomId"])
        assertEquals("游戏", item.metadata.areaName)
        assertEquals("1.2万人看过", item.metadata.watchedText)
        assertEquals("https://i0.hdslb.com/s.jpg", item.metadata.alternateCover)
        assertEquals("small_card_v1", item.raw.str("card_type"))
        assertEquals(2L, page.sections.first { it.id == "liveFollow" }.count)
        assertEquals(1, page.sections.first { it.id == "liveFollow" }.items.size)
        assertEquals(mapOf("area_id" to "86", "parent_area_id" to "2", "sort_type" to ""),
            page.sections.first { it.id == "liveAreas" }.filters.single().values)
    }

    @Test fun liveParentSelectionClearsThePreviousChildAndSort() {
        val data = json("""{"card_list":[{"card_type":"area_entrance_v3","card_data":{"area_entrance_v3":{
            "list":[{"title":"娱乐","area_v2_parent_id":1}]}}}]}""")
        val area = BrowseParsers.liveIndex(data, BrowsePreferences(), 1).sections.single().filters.single()
        val previous = mapOf("area_id" to "86", "parent_area_id" to "2", "sort_type" to "online")
        assertEquals(":1", area.id)
        assertEquals(mapOf("area_id" to "", "parent_area_id" to "1", "sort_type" to ""), previous + area.values)
    }

    @Test fun liveMissingAreaModuleUsesTheExactFourteenBaselineEntrances() {
        val areas = BrowseParsers.liveIndex(json("""{"card_list":[]}"""), BrowsePreferences(), 1)
            .sections.single().filters
        assertEquals(listOf("人气", "虚拟主播", "聊天室", "颜值", "娱乐", "英雄联盟", "王者荣耀", "电台",
            "CS2", "互动玩法", "单机游戏", "视频唱见", "帮我玩", "团播"), areas.map { it.label })
        assertEquals(mapOf("area_id" to "301000", "parent_area_id" to "301", "sort_type" to ""), areas[12].values)
    }

    @Test fun liveFrameFallbackAndSecondListCountDoNotDependOnPageSize() {
        val room = BrowseParsers.live(json("""{"id":1,"uid":42,"title":"直播","cover":"//i0.hdslb.com/c.jpg","system_cover":""}"""))
        assertEquals(room.cover, room.metadata.alternateCover)
        val request = BrowseRequest("liveHome", emptyMap(), emptyMap(), 2, mapOf("loaded" to "1", "count" to "2"), null)
        val page = BrowseParsers.liveSecond(json("""{"list":[{"roomid":2,"title":"直播"}],"count":99}"""),
            BrowsePreferences(), request)
        assertFalse(page.hasMore)
        assertEquals(mapOf("loaded" to "2", "count" to "2"), page.cursor)
    }

    @Test fun followedPgcUsesProgressBeforeNewEpisodeAndShowsRenewalOnlyWhenUnfinished() {
        val request = BrowseRequest("bangumi", emptyMap(), emptyMap(), 1, emptyMap(), 42)
        val section = BrowseParsers.followedPgc(json("""{"total":5,"list":[
            {"season_id":1,"title":"追番","badge":"会员","is_finish":0,"renewal_time":"周二更新",
             "progress":"看到第3话","new_ep":{"index_show":"更新至第5话"}},
            {"season_id":2,"title":"完结","is_finish":1,"renewal_time":"隐藏","progress":"","new_ep":{"index_show":"全12话"}}
        ]}"""), request, false)
        assertEquals("最近追番", section.title)
        assertEquals(listOf("看到第3话", "全12话"), section.items.map { it.subtitle })
        assertEquals(listOf("周二更新", ""), section.items.map { it.metadata.bottomBadge })
        assertTrue(section.hasMore)
        assertEquals(5L, section.count)
    }

    @Test fun timelineMergesOnlyMatchingDateSlotsAndKeepsEpisodeMetadataAndTodaySelection() {
        fun days(text: String) = BrowseParsers.timeline(Json.parseToJsonElement(text) as JsonArray)
        val first = days("""[{"date":"12-22","date_ts":1,"day_of_week":2,"is_today":1,
            "episodes":[{"season_id":1,"episode_id":11,"title":"番剧","follow":1,"pub_time":"18:00","pub_index":"第3话"}]}]""")
        val second = days("""[{"date":"12-22","date_ts":1,"day_of_week":2,
            "episodes":[{"season_id":4,"episode_id":44,"title":"国创"}]}]""")
        val result = BrowseParsers.mergeTimeline(first, second).single()
        assertEquals("12-22 今天", result.label)
        assertEquals(listOf("番剧", "国创"), result.episodes.map { it.title })
        assertEquals(mapOf("seasonId" to "1", "epid" to "11"), result.episodes.first().arguments)
        assertEquals("已追番", result.episodes.first().metadata.badge)
        assertEquals("18:00", result.episodes.first().metadata.bottomBadge)
        assertEquals("第3话", result.episodes.first().subtitle)
        assertEquals(1, first!!.single().episodes.size)
        assertEquals(first, BrowseParsers.mergeTimeline(first, second!!.map { it.copy(timestamp = 2) }))
        assertEquals(second, BrowseParsers.mergeTimeline(null, second))
        assertTrue(BrowseParsers.mergeTimeline(emptyList(), second).isEmpty())
    }

    @Test fun malformedHomeListsAndRequiredNestedModelsAreRejected() {
        val cases: List<() -> Unit> = listOf(
            { BrowseParsers.recommendWeb(json("""{"item":[{"goto":"av","owner":{},"stat":null}]}"""), BrowsePreferences()) },
            { BrowseParsers.recommendApp(json("""{"items":[{"can_play":1,"card_goto":"av","param":"invalid"}]}"""), BrowsePreferences()) },
            { BrowseParsers.hotVideos(json("""{"list":"invalid"}"""), BrowsePreferences()) },
            { BrowseParsers.pgcRank(json("""{"list":[null]}""")) },
            { BrowseParsers.pgcIndex(json("""{"list":[{"season_id":"123"}]}""")) },
            { BrowseParsers.liveIndex(json("""{"card_list":[{"card_type":"small_card_v1","card_data":{}}]}"""), BrowsePreferences(), 1) },
        )
        cases.forEach { assertTrue(runCatching(it).exceptionOrNull() is ApiException) }
    }

    @Test fun appDisplayNumbersDurationAndCountsUseTheBaselineFormatting() {
        assertEquals(12000L, parseDisplayCount("1.2万播放"))
        // Flutter NumUtils.parseNum truncates the binary double after multiplication.
        assertEquals(229_999_999L, parseDisplayCount("2.3亿赞"))
        assertEquals("2.3亿", shortCount(parseDisplayCount("2.3亿赞")))
        assertEquals(0L, parseDisplayCount("-"))
        assertEquals("00:00", browseDuration(0))
        assertEquals("01:02", browseDuration(62))
        assertEquals("01:01:02", browseDuration(3662))
        assertEquals("1万", shortCount(10000))
        assertEquals("1.2万", shortCount(12000))
        assertEquals("BV17x411w7KC", browseAvToBv(170001))
        assertEquals("刚刚", browsePubdate(1700000000, 1700000030))
        assertEquals("2分钟前", browsePubdate(1700000000, 1700000120))
    }

    @Test fun pgcSchemeAndHttpUrlsResolveToTheSameSeasonOrEpisodeContract() {
        assertEquals("video" to mapOf("seasonId" to "123"),
            browseUrlDestination("bilibili://bangumi/season/123"))
        assertEquals("video" to mapOf("epid" to "321"),
            browseUrlDestination("bilibili://pgc/season/ep/321"))
        assertEquals("video" to mapOf("epid" to "321"),
            browseUrlDestination("https://www.bilibili.com/bangumi/play/ep321"))
        assertNull(browseUrlDestination(""))
        assertNull(browseUrlDestination("javascript:alert(1)"))
    }

    @Test fun absentZoneNamesAreNotMatchedAgainstARegexThatMatchesTheEmptyString() {
        val preferences = BrowsePreferences(bannedZone = ".*")
        val app = json("""{"items":[{"card_goto":"av","can_play":1,"param":"170001","title":"视频","args":{"up_id":1}}]}""")
        val hot = json("""{"list":[{"aid":1,"title":"视频","owner":{},"stat":{}}]}""")
        assertEquals(1, BrowseParsers.recommendApp(app, preferences).size)
        assertEquals(1, BrowseParsers.hotVideos(hot, preferences).size)
        val named = json("""{"list":[{"aid":1,"title":"视频","tname":"","owner":{},"stat":{}}]}""")
        assertTrue(BrowseParsers.hotVideos(named, preferences).isEmpty())
    }

    @Test fun horizontalCardsKeepFractionalProgressAndTheFinishedSentinel() {
        for (progress in listOf(12.5, -1.0, 0.0)) {
            val item = BrowseParsers.hotVideos(json("""{"list":[{"aid":1,"title":"视频","duration":100,
                "progress":$progress,"owner":{},"stat":{}}]}"""), BrowsePreferences()).single()
            assertEquals(progress, item.metadata.progressSeconds!!, 0.0)
            assertEquals(100L, item.metadata.durationSeconds)
        }
    }

    @Test fun appUriDimensionsUseDecodedQueryValuesAndTheBaselineRotationRule() {
        assertTrue(browseIsVerticalFromUri("bilibili://video/170001?player_width=1080&player_height=1920"))
        assertFalse(browseIsVerticalFromUri("bilibili://video/170001?player_width=1080&player_height=1920&player_rotate=1"))
        assertTrue(browseIsVerticalFromUri("bilibili://video/170001?player_width=1920&player_height=1080&player_rotate=1"))
        assertTrue(browseIsVerticalFromUri("bilibili://video/170001?player_width=1080&player_height=%31%39%32%30"))
        assertFalse(browseIsVerticalFromUri("bilibili://video/170001?player_width=1"))
        assertFalse(browseIsVerticalFromUri("bilibili://video/170001?player_width=wide&player_height=2"))
        assertFalse(browseIsVerticalFromUri("bilibili://video/170001?player_width=%zz&player_height=2"))
        val item = BrowseParsers.recommendApp(json("""{"items":[{"card_goto":"av","can_play":1,
            "param":"170001","title":"竖屏视频","uri":"bilibili://video/170001?player_width=1080&player_height=1920"}]}"""),
            BrowsePreferences()).single()
        assertTrue(item.metadata.isVertical)
    }

    @Test fun horizontalAndWebCardDatesKeepTheirDifferentBaselineFormats() {
        fun seconds(year: Int, month: Int, day: Int, hour: Int = 12) =
            LocalDateTime.of(year, month, day, hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        val now = seconds(2026, 12, 22)
        assertEquals("", historyViewTime(0, now))
        assertEquals("今天 11:00", historyViewTime(seconds(2026, 12, 22, 11), now))
        assertEquals("昨天 23:00", historyViewTime(seconds(2025, 12, 31, 23), seconds(2026, 1, 1, 0)))
        assertEquals("12-20 12:00", historyViewTime(seconds(2026, 12, 20), now))
        assertEquals("2025-12-20 12:00", historyViewTime(seconds(2025, 12, 20), now))
        assertEquals("", browsePubdate(null, now))
        assertEquals("", browsePubdate(0, now))
        assertEquals("昨天 11:00", browsePubdate(seconds(2026, 12, 21, 11), now))
        assertEquals("2天前", browsePubdate(seconds(2026, 12, 20), now))
        assertEquals("02-03", browsePubdate(seconds(2026, 2, 3), now))
        assertEquals("2-3", browsePubdate(seconds(2026, 2, 3), now, compact = true))
        assertEquals("2025-02-03", browsePubdate(seconds(2025, 2, 3), now))
        assertEquals("25-2-3", browsePubdate(seconds(2025, 2, 3), now, compact = true))
        assertEquals("刚刚", browsePubdate(now + 60, now))
    }
}
