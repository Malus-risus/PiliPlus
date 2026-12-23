package com.example.piliplus.feature.tools

import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.asObject
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal data class MusicArtist(val mid: Long, val name: String, val identity: String, val face: String)
internal data class SongHeat(val date: Long, val heat: Long)
internal data class MusicDetail(
    val title: String, val cover: String, val publish: String, val origin: String, val album: String, val source: String,
    val artists: List<MusicArtist>, val badges: List<String>, val mv: Map<String, String>,
    val lastHeat: Long, val plays: Long, val relations: Long, val heat: List<SongHeat>,
    val wished: Boolean, val wishes: Long?, val oid: Long, val type: Int, val comments: Long,
)

internal data class MusicVideo(
    val bvid: String, val cid: Long, val title: String, val cover: String, val author: String,
    val duration: Int, val plays: Long, val danmaku: Long, val labels: List<String>,
)

internal data class MusicReply(
    val id: Long, val mid: Long, val name: String, val face: String, val level: Int,
    val time: Long, val location: String, val text: String, val likes: Long, val action: Int,
    val count: Long, val children: List<MusicReply>, val pictures: List<String>, val canDelete: Boolean,
    val upReply: Boolean = false,
)

internal data class MusicReplies(val list: List<MusicReply>, val count: Long, val end: Boolean)

internal fun musicCount(n: Long): String {
    if (n < 10_000) return n.toString()
    val scale = if (n >= 100_000_000) 100_000_000 else 10_000
    return "%.1f".format(Locale.ROOT, n.toDouble() / scale).removeSuffix(".0") + if (scale == 10_000) "万" else "亿"
}

private fun JsonObject.image(key: String) = string(key).let { if (it.startsWith("//")) "https:$it" else it }

internal fun musicDetail(data: JsonObject): MusicDetail {
    val heat = data.obj("hot_song_heat")
    val comment = data.obj("music_comment")
    val title = data.string("music_title")
    require(title.isNotBlank()) { "没有数据" }
    return MusicDetail(
        title, data.image("mv_cover"), data.string("music_publish"),
        data.string("origin_artist", data.string("origin_artist_list")), data.string("album"), data.string("music_source"),
        data.array("artists_list").filterIsInstance<JsonObject>().map {
            MusicArtist(it.long("mid"), it.string("name"), it.string("identity"), it.image("face"))
        },
        (data.array("achievement").mapNotNull { (it as? JsonPrimitive)?.contentOrNull } +
            listOf(data.string("music_rank"), data.string("recreation_rank"))).filter(String::isNotEmpty),
        buildMap {
            if (data.long("mv_cid") > 0) {
                val bvid = data.string("mv_bvid").takeIf(String::isNotBlank)
                val aid = data.long("mv_aid").takeIf { it > 0 }
                bvid?.let { put("bvid", it) }
                aid?.let { put("aid", it.toString()) }
                if (bvid != null || aid != null) put("cid", data.long("mv_cid").toString())
            }
        },
        heat.long("last_heat"), data.long("listen_pv"), data.long("music_relation"),
        heat.array("song_heat").asReversed().filterIsInstance<JsonObject>().mapNotNull {
            val date = it.long("date")
            if (date in 1..253402300799L) SongHeat(date, it.long("heat")) else null
        },
        data.boolean("wish_listen"), (data["wish_count"] as? JsonPrimitive)?.longOrNull,
        comment.long("oid"), comment.int("page_type", 47), comment.long("nums", -1),
    )
}

internal fun musicVideos(data: JsonObject) = data.array("list").filterIsInstance<JsonObject>().mapNotNull { row ->
    val bv = row.string("bvid").takeIf { it.isNotBlank() } ?: return@mapNotNull null
    MusicVideo(bv, row.long("cid"), row.string("title"), row.image("cover"), row.string("up_nick_name"),
        row.int("duration"), row.long("play"), row.long("danmu"),
        row.array("label_list").map { it.asObject().string("name") }.filter(String::isNotBlank))
}

private fun musicReply(row: JsonObject, child: Boolean = false, ownerMid: Long = 0, upMid: Long = 0): MusicReply? {
    val id = row.long("rpid_str", row.long("rpid"))
    if (id <= 0) return null
    val user = row.obj("member")
    val body = row.obj("content")
    val control = row.obj("reply_control")
    val memberMid = user.long("mid", row.long("mid"))
    val canDelete = control.boolean("is_delete") || row.obj("folder").boolean("has_del") ||
        row.obj("config").boolean("show_del") || (ownerMid > 0 && (ownerMid == upMid || ownerMid == memberMid))
    return MusicReply(id, memberMid, user.string("uname"), user.image("avatar"),
        user.obj("level_info").int("current_level"), row.long("ctime"), control.string("location"),
        body.string("message"), row.long("like"), row.int("action"), row.long("rcount"),
        if (child) emptyList() else row.array("replies").mapNotNull { musicReply(it.asObject(), true, ownerMid, upMid) },
        body.array("pictures").map { it.asObject().image("img_src") }.filter(String::isNotBlank),
        canDelete, control.boolean("up_reply"))
}

internal class MusicRepository(private val bili: BiliRepository) {
    private val api = bili.api

    suspend fun detail(id: String): MusicDetail {
        require(id.isMusicId())
        return musicDetail(api.get(BiliEndpoints.bgmDetail,
            mapOf("music_id" to id, "relation_from" to "bgm_page"), wbi = true))
    }

    suspend fun videos(id: String) = musicVideos(api.get(BiliEndpoints.bgmRecommend, mapOf("music_id" to id)))

    suspend fun videoArgs(video: MusicVideo): Map<String, String> {
        val page = if (video.cid > 0) null else bili.pages(video.bvid).array("items").firstOrNull().asObject()
        val cid = page?.long("cid") ?: video.cid
        require(cid > 0)
        return buildMap {
            put("bvid", video.bvid)
            put("cid", cid.toString())
            put("cover", video.cover)
            put("title", video.title)
            page?.obj("dimension")?.let { put("dimension", it.toString()) }
        }
    }

    fun loggedIn() = !api.session.csrfFor("https://api.bilibili.com/").isNullOrBlank()

    suspend fun wish(id: String, old: MusicDetail): MusicDetail {
        api.post(BiliEndpoints.wishUpdate, mapOf("music_id" to id, "state" to if (old.wished) 2 else 1))
        return old.copy(wished = !old.wished, wishes = old.wishes?.let { (it + if (old.wished) -1 else 1).coerceAtLeast(0) })
    }

    suspend fun replies(item: MusicDetail, page: Int, hot: Boolean): MusicReplies {
        val data = bili.replies(item.oid, page, item.type, if (hot) 1 else 0)
        val rows = data.array("replies")
        val count = data.obj("page").long("count", item.comments)
        val ownerMid = api.session.cookieHeader("https://api.bilibili.com/").orEmpty()
            .split(';').firstNotNullOfOrNull { cookie ->
                val part = cookie.trim()
                part.takeIf { it.startsWith("DedeUserID=") }?.substringAfter('=')?.toLongOrNull()
            } ?: 0L
        val upMid = data.obj("upper").long("mid")
        val replies = buildList {
            if (page == 1) musicReply(data.obj("top").obj("upper"), ownerMid = ownerMid, upMid = upMid)?.let { add(it) }
            rows.mapNotNullTo(this) { musicReply(it.asObject(), ownerMid = ownerMid, upMid = upMid) }
        }
        return MusicReplies(replies, count, rows.size < 20 || (count >= 0 && page * 20L >= count))
    }

    suspend fun react(item: MusicDetail, reply: MusicReply, action: Int): MusicReply {
        val remove = reply.action == action
        if (action == 1) bili.likeReply(item.oid, reply.id, !remove, item.type)
        else api.post(BiliEndpoints.hateReply, mapOf("oid" to item.oid, "type" to item.type,
            "rpid" to reply.id, "action" to if (remove) 0 else 1))
        val next = if (remove) 0 else action
        val delta = when { next == 1 -> 1; reply.action == 1 -> -1; else -> 0 }
        return reply.copy(action = next, likes = (reply.likes + delta).coerceAtLeast(0))
    }

    suspend fun send(item: MusicDetail, text: String, root: Long, parent: Long) =
        bili.addReply(item.oid, text, item.type, root, parent)

    suspend fun delete(item: MusicDetail, id: Long) = bili.deleteReply(item.oid, id, item.type)
    suspend fun later(bvid: String) = bili.addWatchLater(bvid)
}
