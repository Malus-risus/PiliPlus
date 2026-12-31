package com.example.piliplus

import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import com.example.piliplus.feature.browse.historyDestination
import com.example.piliplus.feature.browse.offlineHistoryRoom
import com.example.piliplus.feature.browse.watchLaterArguments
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

// An identical row loaded for another session must replace the old click callback.
internal class MineCard(
    val title: String,
    val cover: String,
    val target: MineTarget? = null,
    val notice: String? = null,
    val subtitle: String? = null,
    val badge: String? = null,
    val badgeStyle: MineBadge = MineBadge.PRIMARY,
    val time: String? = null,
    val progress: Float? = null,
    val raw: JsonObject = JsonObject(emptyMap()),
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
    val offline = history && offlineHistoryRoom()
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
        target = if (history) historyDestination()?.let { MineTarget(it.first, it.second) }
            else watchLaterArguments()?.let { MineTarget("video", it) },
        raw = this,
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
