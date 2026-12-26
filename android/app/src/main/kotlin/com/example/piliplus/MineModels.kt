package com.example.piliplus

import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal enum class MineTab(val title: String, val route: String) {
    FAVORITE("我的收藏", "favorite"),
    HISTORY("观看记录", "history"),
    LATER("稍后再看", "later"),
    SUB("我的订阅", "subscription"),
}

@Serializable
internal data class MineProfile(
    val mid: Long,
    val name: String,
    val face: String,
    val vip: Boolean = false,
    val annualVip: Boolean = false,
    val senior: Boolean = false,
    val level: Int = 0,
    val coins: String? = null,
    val experience: Long? = null,
    val next: Long? = null,
) {
    val progress: Float get() = if (next != null && next > 0) {
        ((experience ?: 0L).toFloat() / next).coerceIn(0f, 1f)
    } else 0f
}

internal fun JsonObject.mineProfile(): MineProfile {
    val level = obj("level_info")
    val current = level.int("current_level")
    val experience = level.numberOrNull("current_exp")
    val vip = int("vipStatus") > 0
    return MineProfile(
        mid = long("mid"), name = string("uname"), face = string("face"),
        vip = vip, annualVip = vip && int("vipType") == 2,
        senior = int("is_senior_member") == 1, level = current,
        coins = string("money").toDoubleOrNull()?.takeIf(Double::isFinite)?.toString(),
        experience = experience, next = if (current == 6) experience else level.numberOrNull("next_exp"),
    )
}

internal data class MineStats(val dynamics: Long?, val following: Long?, val followers: Long?)

internal fun JsonObject.mineStats() = MineStats(
    numberOrNull("dynamic_count"), numberOrNull("following"), numberOrNull("follower"),
)

private fun JsonObject.numberOrNull(key: String) = (this[key] as? JsonPrimitive)?.longOrNull

internal data class MineTarget(val route: String, val args: Map<String, String> = emptyMap())
internal enum class MineBadge { PRIMARY, GRAY, ERROR }

internal data class MineCard(
    val title: String,
    val cover: String,
    val target: MineTarget? = null,
    val notice: String? = null,
    val subtitle: String? = null,
    val badge: String? = null,
    val badgeStyle: MineBadge = MineBadge.PRIMARY,
    val time: String? = null,
    val progress: Float? = null,
)

internal data class MineSection(
    val cards: List<MineCard> = emptyList(),
    val count: Int? = null,
    val page: Int = 1,
    val max: Long = 0L,
    val viewAt: Long = 0L,
    val end: Boolean = false,
    val error: String? = null,
    val scrollReset: Int = 0,
)

internal fun JsonObject.minePage(tab: MineTab, previous: MineSection): MineSection {
    val list = array("list").filterIsInstance<JsonObject>()
    val history = tab == MineTab.HISTORY
    val count = if (history) null else string("count").toIntOrNull()
    val cards = previous.cards + list.map { it.mineCard(tab) }
    val last = list.lastOrNull()
    val max = if (history) last?.obj("history")?.long("oid") ?: 0L else 0L
    val viewAt = if (history) last?.long("view_at") ?: 0L else 0L
    val exhausted = when (tab) {
        MineTab.FAVORITE, MineTab.SUB -> !boolean("has_more", true)
        MineTab.HISTORY -> previous.max == max && previous.viewAt == viewAt
        MineTab.LATER -> false
    }
    return MineSection(
        cards = cards, count = count, page = previous.page + 1, max = max, viewAt = viewAt,
        end = list.isEmpty() || exhausted || (count != null && cards.size >= count),
        scrollReset = previous.scrollReset,
    )
}

private fun mineTime(seconds: Long): String {
    val minutes = String.format(Locale.ROOT, "%02d:%02d", seconds / 60 % 60, seconds % 60)
    return if (seconds < 3600) minutes else String.format(Locale.ROOT, "%02d:%s", seconds / 3600, minutes)
}

private fun JsonObject.mineCard(tab: MineTab): MineCard {
    val title = string("title")
    val cover = string(if (tab == MineTab.LATER) "pic" else "cover")
    if (tab == MineTab.FAVORITE || tab == MineTab.SUB) {
        val favorite = tab == MineTab.FAVORITE
        val folder = favorite || int("type") == 11
        val id = string("id")
        val badge = when {
            favorite -> null
            folder -> "收藏夹"
            int("type") == 21 -> "合集"
            else -> "其它(${string("type", "null")})"
        }
        val invalid = !favorite && int("state") == 1
        val visibility = if ((int("attr") and 1) == 0) "公开" else "私密"
        val args = buildMap {
            put("id", id)
            put("name", title)
            if (folder) put("mediaId", id) else put("seasonId", id)
            if (!favorite) put("type", string("type"))
        }
        return MineCard(
            title, cover,
            target = if (invalid || long("id") <= 0) null
                else MineTarget(if (folder) "favoriteFolder" else "subscriptionDetail", args),
            notice = if (invalid) "该${badge}已失效" else null,
            subtitle = if (favorite) " 共${int("media_count")}条视频 · $visibility" else null,
            badge = badge,
        )
    }

    val history = tab == MineTab.HISTORY
    val record = obj("history")
    val offline = record.string("business") == "live" && int("live_status") != 1
    val charging = obj("charging_pay").string("level").isNotEmpty()
    val saved = int("is_fav") == 1
    val badge = when {
        history && saved -> "已收藏"
        history -> string("badge").ifEmpty { null }
        charging -> "充电专属"
        obj("rights").int("is_cooperation") == 1 -> "合作"
        string("pgc_label").isNotEmpty() -> string("pgc_label")
        boolean("is_pugv") -> "课堂"
        else -> null
    }
    val duration = long("duration")
    val progress = long("progress")
    val time = when {
        duration == 0L && (history || progress == 0L) -> null
        progress == -1L -> "已看完"
        !history && progress == 0L -> mineTime(duration)
        else -> "${mineTime(progress)}/${mineTime(duration)}"
    }
    return MineCard(
        title, cover,
        target = if (history) historyTarget(record, offline) else laterTarget(),
        notice = if (offline) "直播未开播" else null,
        badge = badge,
        badgeStyle = when {
            history && (saved || offline) -> MineBadge.GRAY
            !history && charging -> MineBadge.ERROR
            else -> MineBadge.PRIMARY
        },
        time = time,
        progress = when {
            time == null || progress == 0L -> null
            progress == -1L -> 1f
            duration > 0L -> (progress.toFloat() / duration).coerceIn(0f, 1f)
            else -> null
        },
    )
}

private val episodeLink = Regex("(ep|ss)([0-9]+)")

private fun episodeArgs(uri: String): Map<String, String>? {
    val (kind, id) = episodeLink.find(uri)?.destructured ?: return null
    return mapOf((if (kind == "ss") "seasonId" else "epId") to id)
}

private fun JsonObject.historyTarget(record: JsonObject, offline: Boolean): MineTarget? {
    val business = record.string("business")
    val oid = record.long("oid")
    if ("article" in business) {
        val id = if (business == "article-list") record.long("cid") else oid
        return if (id > 0) MineTarget("article", mapOf("id" to id.toString())) else null
    }
    if (business == "live") {
        return if (offline || oid <= 0) null else MineTarget("live", mapOf("roomId" to oid.toString()))
    }
    val args = buildMap {
        numberOrNull("progress")?.let { put("startMs", (it.coerceAtLeast(0) * 1000).toString()) }
        when (business) {
            "pgc" -> {
                if (record.long("epid") <= 0) return null
                put("epId", record.string("epid"))
            }
            "cheese" -> {
                putAll(episodeArgs(string("uri")) ?: return null)
                put("videoType", "pugv")
                if (oid > 0) put("aid", oid.toString())
            }
            else -> {
                if (oid > 0) put("aid", oid.toString())
                if (record.string("bvid").isNotBlank()) put("bvid", record.string("bvid"))
                if ("bvid" !in this && "aid" !in this) return null
                if (record.long("cid") > 0) put("cid", record.string("cid"))
                else if (record.int("page") > 0) put("p", record.string("page"))
            }
        }
    }
    return MineTarget("video", args)
}

private fun JsonObject.laterTarget(): MineTarget? {
    val args = buildMap {
        when {
            boolean("is_pugv") -> {
                if (long("aid") <= 0) return null
                put("videoType", "pugv")
                put("seasonId", string("aid"))
            }
            boolean("is_pgc") -> {
                val episode = obj("bangumi").long("ep_id")
                if (episode > 0) put("epId", episode.toString())
                else putAll(episodeArgs(string("redirect_url")) ?: return null)
                put("viewLater", "true")
            }
            else -> {
                if (long("aid") > 0) put("aid", string("aid"))
                if (string("bvid").isNotBlank()) put("bvid", string("bvid"))
                if ("bvid" !in this && "aid" !in this) return null
                if (long("cid") > 0) put("cid", string("cid"))
                put("viewLater", "true")
            }
        }
    }
    return MineTarget("video", args)
}
