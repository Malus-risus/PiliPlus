package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal enum class FavoriteTab(val title: String) {
    Video("视频"), Anime("追番"), Cinema("追剧"), Article("专栏"), Note("笔记"), Topic("话题"), Course("课堂");

    val pgc get() = this == Anime || this == Cinema
}

internal data class FavoriteSection(val tab: FavoriteTab, val filter: Int = if (tab.pgc) 2 else 0) {
    val published get() = tab == FavoriteTab.Note && filter == 1
}

/** The folder list uses LibrarySearchViewModel. Each other tab has its own paging contract. */
internal class FavoriteContent(api: BiliApiClient, private val mid: Long?, checksMain: Boolean = false) {
    private val reader = BrowseHttpReader(if (checksMain) api else api.boundTo(BiliEndpoints.userFavFolder)) {
        System.currentTimeMillis() / 1000
    }

    suspend fun load(section: FavoriteSection, page: Int, loaded: Int): BrowsePage {
        val (path, query) = when (section.tab) {
            FavoriteTab.Anime, FavoriteTab.Cinema -> BiliEndpoints.favPgc to mapOf(
                "vmid" to (mid ?: 0L), "type" to if (section.tab == FavoriteTab.Anime) 1 else 2,
                "follow_status" to section.filter, "pn" to page,
            )
            FavoriteTab.Article -> BiliEndpoints.favArticle to mapOf("page_size" to 20, "page" to page)
            FavoriteTab.Note -> (if (section.published) BiliEndpoints.userNoteList else BiliEndpoints.noteList) to
                mapOf("pn" to page, "ps" to 10)
            FavoriteTab.Topic -> BiliEndpoints.favTopicList to mapOf(
                "page_size" to 24, "page_num" to page, "web_location" to "333.1387",
            )
            FavoriteTab.Course -> BiliEndpoints.favPugv to mapOf(
                "mid" to (mid ?: 0L), "ps" to 20, "pn" to page, "web_location" to "333.1387",
            )
            FavoriteTab.Video -> error("请使用收藏夹列表")
        }
        val envelope = reader.get(path, parameters = { account, url ->
            if (section.tab == FavoriteTab.Note) query + ("csrf" to account.csrfFor(url).orEmpty()) else query
        }, headers = { account, url -> BiliBrowseDataSource.headers(browseAccountMetadata(account, url)) })
        BiliBrowseDataSource.checkCode(envelope)
        val data = envelope.obj("data")
        val topics = data.obj("topic_list")
        val entries = when (section.tab) {
            FavoriteTab.Topic -> topics.list("topic_items")
            FavoriteTab.Article, FavoriteTab.Course -> data.list("items")
            else -> data.list("list")
        }
        val more = entries.isNotEmpty() && when (section.tab) {
            FavoriteTab.Article -> data.flag("has_more") != false
            FavoriteTab.Course -> data.obj("page").flag("next") != false
            FavoriteTab.Topic -> loaded + entries.size < topics.obj("page_info").number("total", Long.MAX_VALUE)
            else -> true
        }
        return BrowsePage(entries.map { section.item(it) }, hasMore = more)
    }

    private fun FavoriteSection.item(raw: JsonObject): BrowseItem {
        val id = raw.str(when (tab) {
            FavoriteTab.Article -> "opus_id"
            FavoriteTab.Note -> if (published) "cvid" else "note_id"
            FavoriteTab.Topic -> "id"
            else -> "season_id"
        })
        return when (tab) {
            FavoriteTab.Article -> BrowseItem(id, raw.str("content"), cover = secureImage(raw.textAt("cover", "url")),
                kind = BrowseKind.Article, destination = "articlePage", arguments = mapOf("type" to "opus", "id" to id), raw = raw)
            FavoriteTab.Note -> BrowseItem(id, raw.str("title"), cover = secureImage(raw.textAt("arc", "pic")),
                kind = BrowseKind.Text, destination = "webview".takeIf { raw.str("web_url").isNotEmpty() },
                arguments = mapOf("url" to raw.str("web_url"), "inApp" to "true"), raw = raw)
            FavoriteTab.Topic -> BrowseItem(id, raw.str("name"), kind = BrowseKind.Topic, destination = "dynTopic",
                arguments = mapOf("id" to id, "name" to raw.str("name")), raw = raw)
            else -> BrowseItem(id, raw.str("title"), cover = secureImage(raw.str("cover")), kind = BrowseKind.Season,
                destination = "video", arguments = mapOf("seasonId" to id, "videoType" to if (tab.pgc) "pgc" else "pugv"), raw = raw)
        }
    }

    suspend fun change(section: FavoriteSection, ids: List<String>, status: Int): String {
        val positiveId = Regex("0*[1-9][0-9]*")
        require(ids.isNotEmpty() && ids.all(positiveId::matches))
        val joined = ids.joinToString(",")
        var json: JsonObject? = null
        val (path, fields) = when (section.tab) {
            FavoriteTab.Anime, FavoriteTab.Cinema -> if (status == 0) {
                BiliEndpoints.pgcDel to mapOf("season_id" to ids.single())
            } else {
                require(status in 1..3 && status != section.filter)
                BiliEndpoints.pgcUpdate to mapOf("season_id" to joined, "status" to status)
            }
            FavoriteTab.Note -> if (section.published) BiliEndpoints.delPublishNote to mapOf("cvids" to joined)
                else BiliEndpoints.delNote to mapOf("note_ids" to joined)
            FavoriteTab.Article -> {
                json = buildJsonObject {
                    putJsonObject("entity") {
                        put("object_id_str", ids.single())
                        putJsonObject("type") { put("biz", 2) }
                    }
                    put("action", 4)
                }
                BiliEndpoints.communityAction to emptyMap<String, String>()
            }
            FavoriteTab.Topic -> BiliEndpoints.delFavTopic to mapOf("topic_id" to ids.single())
            FavoriteTab.Course -> BiliEndpoints.delFavPugv to mapOf("season_id" to ids.single())
            FavoriteTab.Video -> error("请使用收藏夹列表")
        }
        val result = reader.post(path, parameters = { session, url ->
            val account = browseAccountMetadata(session, url)
            require(account.loggedIn && account.mid == mid && !session.csrfFor(url).isNullOrBlank()) { "账号未登录" }
            fields + ("csrf" to session.csrfFor(url))
        }, headers = { session, url -> BiliBrowseDataSource.headers(browseAccountMetadata(session, url)) }, json = json)
        BiliBrowseDataSource.checkCode(result)
        return when {
            section.tab.pgc -> result.textAt("result", "toast")
            section.tab == FavoriteTab.Note -> "删除成功"
            else -> "已取消收藏"
        }
    }
}
