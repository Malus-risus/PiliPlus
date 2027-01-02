package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.serialization.json.JsonObject

/** Member-space and relation routes backed by the same Bilibili endpoints as Flutter. */
internal class BrowseMemberSource(
    private val repository: BiliRepository,
    private val settings: SettingsRepository? = null,
    private val isCurrent: () -> Boolean = { true },
) {
    val routes: Set<String> = setOf("member", "memberVideos", "memberDynamics", "memberSearch", "following", "fans", "blacklist", "followGroups")
    val capabilities: Set<String> = setOf("follow", "unfollow", "block", "unblock", "createGroup")

    suspend fun load(route: String, request: BrowseRequest): BrowsePage {
        require(request.page > 0) { "页码无效" }
        return when (BrowseRoutes.normalize(route)) {
            "member" -> loadMember(request)
            "memberVideos" -> loadMemberVideos(request)
            "memberDynamics" -> loadMemberDynamics(request)
            "memberSearch" -> {
                val page = loadMemberSearchDynamics(repository, targetMid(request), request.page,
                    request.parameters["keyword"].orEmpty(), request.cursor["offset"].orEmpty())
                BrowsePage(page.items, mapOf("offset" to page.nextOffset), page.hasMore,
                    retainDuplicates = true, totalResults = page.total ?: 0)
            }
            "following" -> loadFollowing(request)
            "fans" -> loadFans(request)
            "blacklist" -> loadBlacklist(request)
            "followGroups" -> loadFollowGroups(request)
            else -> throw UnsupportedOperationException("此内容尚未迁移")
        }
    }

    suspend fun perform(action: BrowseAction): BrowseActionResult {
        if (action.name !in capabilities) throw UnsupportedOperationException("此操作尚未迁移")
        return when (action.name) {
            "follow" -> relationAction(action, 1, "关注成功")
            "unfollow" -> relationAction(action, 2, "取消关注成功")
            "block" -> relationAction(action, 5, "屏蔽成功")
            "unblock" -> relationAction(action, 6, "移除成功")
            "createGroup" -> createGroup(action)
            else -> throw UnsupportedOperationException("此操作尚未迁移")
        }
    }

    private suspend fun loadMember(request: BrowseRequest): BrowsePage {
        val mid = targetMid(request)
        val info = repository.member(mid)
        val card = repository.memberCard(mid)
        val stats = repository.memberStats(mid)
        val relation = repository.relation(mid)
        val parsed = BrowseParsers.member(JsonObject(info + card.obj("card") + card + stats + relation + mapOf("relation" to relation)))
        val attribute = relation.str("attribute").toLongOrNull() ?: 0L
        val item = parsed.copy(metadata = BrowseCardMetadata(
            ownerName = parsed.title, ownerMid = mid,
            follows = stats.str("follower").toLongOrNull() ?: card.str("follower").toLongOrNull(),
            followed = attribute != 0L && attribute != 128L && attribute != -1L, pubdate = relation.str("mtime").toLongOrNull(),
        ))
        return BrowsePage(items = listOf(item), hasMore = false, advancePage = false)
    }

    private suspend fun loadMemberVideos(request: BrowseRequest): BrowsePage {
        val keyword = firstText(request.filters["keyword"].orEmpty(), request.arguments["keyword"].orEmpty()).trim()
        val order = firstText(request.filters["order"].orEmpty(), request.arguments["order"].orEmpty(), "pubdate").trim()
        require(order in VIDEO_ORDERS) { "投稿排序无效" }
        val data = repository.memberVideos(targetMid(request), request.page, keyword, order)
        val list = data.obj("list").takeIf { it.isNotEmpty() } ?: data
        return listPage(data, BrowseParsers.objects(list, "vlist").map(::memberVideo), request, VIDEO_PAGE_SIZE)
    }

    private suspend fun loadMemberDynamics(request: BrowseRequest): BrowsePage {
        val mid = targetMid(request)
        var offset = request.cursor["offset"].orEmpty()
        val seen = mutableSetOf<String>()
        while (true) {
            val data = repository.memberDynamics(mid, offset)
            val items = BrowseParsers.objects(data, "items").map(BrowseParsers::dynamic)
            val previous = if (offset.isBlank()) request.cursor else mapOf("offset" to offset)
            val page = BrowsePaging.page(data, items, request.page, PAGE_SIZE, previousCursor = previous)
            if (items.isNotEmpty() || (data.flag("has_more") != true && data.flag("load_next") != true)) return page.copy(totalResults = totalResults(data))
            val next = data.str("offset")
            if (next.isBlank() || next == offset || !seen.add(next)) return page.copy(hasMore = false)
            offset = next
        }
    }

    private suspend fun loadFollowing(request: BrowseRequest): BrowsePage {
        val mid = targetMid(request, fallbackToCurrent = true)
        val keyword = request.filters["keyword"] ?: request.arguments["keyword"]
        if (keyword == null) {
            val data = repository.followings(mid, request.page)
            return listPage(data, memberObjects(data).map(::memberItem), request)
        }
        require(mid == request.currentMid && isCurrent()) { "账号已切换" }
        val data = repository.api.get(
            BiliEndpoints.followSearch,
            mapOf("vmid" to mid, "pn" to request.page, "ps" to PAGE_SIZE, "order" to "desc",
                "order_type" to "attention", "gaia_source" to "main_web", "name" to keyword, "web_location" to "333.999"),
            wbi = true,
        )
        val items = BrowseParsers.objects(data, "list").map(::memberItem)
        return BrowsePage(items, hasMore = items.isNotEmpty(), advancePage = items.isNotEmpty(), retainDuplicates = true)
    }

    private suspend fun loadFans(request: BrowseRequest): BrowsePage {
        val data = repository.fans(targetMid(request, fallbackToCurrent = true), request.page)
        return listPage(data, memberObjects(data).map(::memberItem), request)
    }

    private suspend fun loadBlacklist(request: BrowseRequest): BrowsePage {
        require(request.currentMid?.let { it > 0 } == true) { "账号未登录" }
        val data = repository.blacklist(request.page)
        val items = memberObjects(data).map(::memberItem)
        val total = data.str("total").toIntOrNull()?.takeIf { it >= 0 }
        // Only the ViewModel knows how many rows earlier short pages supplied.
        return BrowsePage(
            items = items,
            hasMore = items.isNotEmpty() && (request.page > 1 || total == null || items.size < total),
            retainDuplicates = true,
            advancePage = items.isNotEmpty(),
            totalResults = total,
        )
    }

    private suspend fun loadFollowGroups(request: BrowseRequest): BrowsePage {
        require(request.currentMid?.let { it > 0 } == true) { "账号未登录" }
        val tag = firstText(request.arguments["tagid"].orEmpty(), request.arguments["tagId"].orEmpty(),
            request.arguments["tag_id"].orEmpty(), request.arguments["id"].orEmpty(),
            request.filters["tagid"].orEmpty(), request.filters["tagId"].orEmpty()).trim()
        if (tag.isBlank()) return BrowsePage(memberObjects(repository.followTags()).map(::groupItem), hasMore = false, advancePage = false)
        val data = repository.followTag(positiveId(tag, "分组标识缺失"), request.page)
        return listPage(data, memberObjects(data).map(::memberItem), request)
    }

    private suspend fun relationAction(action: BrowseAction, code: Int, message: String): BrowseActionResult {
        val mid = actionMid(action)
        val generation = settings?.blacklistGeneration?.value
        if (code == 5 || code == 6) check(isCurrent()) { "账号已切换" }
        val localOnly = code == 5 && action.currentMid == null
        if (localOnly) checkNotNull(settings) { "无法保存黑名单" }
        else repository.modifyRelation(mid, code)
        if (settings != null && generation != null && (code == 5 || code == 6)) {
            settings.setUserBlocked(mid, code == 5, generation, isCurrent)
        }
        return BrowseActionResult(message, refresh = !localOnly && (action.route != "blacklist" || code != 6))
    }

    private suspend fun createGroup(action: BrowseAction): BrowseActionResult {
        val name = action.values["name"] ?: action.arguments["name"] ?: ""
        require(name.isNotBlank()) { "名称不能为空" }
        repository.api.post(BiliEndpoints.createFollowTag, mapOf("tag" to name),
            query = mapOf("x-bili-device-req-json" to """{"platform":"web","device":"pc","spmid":"333.1387"}"""))
        return BrowseActionResult("创建成功")
    }

    private fun targetMid(request: BrowseRequest, fallbackToCurrent: Boolean = false): Long {
        val raw = firstText(request.arguments["mid"].orEmpty(), request.arguments["uid"].orEmpty(),
            request.arguments["vmid"].orEmpty(), request.filters["mid"].orEmpty(), request.filters["uid"].orEmpty()).trim()
        if (raw.isBlank() && fallbackToCurrent) return request.currentMid?.takeIf { it > 0 } ?: throw IllegalArgumentException("账号未登录")
        return positiveId(raw, "用户标识缺失")
    }

    private fun actionMid(action: BrowseAction): Long {
        val item = action.item
        val ids = listOfNotNull(item?.arguments?.get("mid"), item?.arguments?.get("uid"), item?.raw?.str("mid"),
            item?.raw?.str("uid"), item?.id, action.values["mid"], action.values["fid"],
            action.arguments["mid"], action.arguments["uid"], action.arguments["fid"])
        return ids.firstNotNullOfOrNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0 } }
            ?: throw IllegalArgumentException("用户标识缺失")
    }

    private fun memberVideo(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.video(entry)
        val duration = memberDuration(entry.str("length")).takeIf { it > 0 } ?: parsed.metadata.durationSeconds
        val position = entry.str("playback_position").toDoubleOrNull()
        val lesson = entry.number("is_lesson_video") == 1L
        val badge = when {
            lesson -> "课堂"
            entry.flag("is_charging_arc") == true -> "充电专属"
            entry.number("is_union_video") == 1L -> "合作"
            else -> parsed.metadata.badge
        }
        val args = if (lesson) parsed.arguments + mapOf("videoType" to "pugv") +
            entry.str("season_id").takeIf(String::isNotBlank)?.let { mapOf("seasonId" to it) }.orEmpty() else parsed.arguments
        val redirect = if (lesson) null else browseUrlDestination(entry.str("jump_url"))?.takeIf { it.first == "video" }
        return parsed.copy(destination = redirect?.first ?: parsed.destination, arguments = args + redirect?.second.orEmpty(), metadata = parsed.metadata.copy(
            durationSeconds = duration, ownerMid = entry.str("mid").toLongOrNull() ?: parsed.metadata.ownerMid,
            views = firstText(entry.str("play"), parsed.metadata.views?.toString().orEmpty()).toLongOrNull(),
            danmaku = firstText(entry.str("video_review"), parsed.metadata.danmaku?.toString().orEmpty()).toLongOrNull(),
            pubdate = entry.str("created").toLongOrNull() ?: parsed.metadata.pubdate, badge = badge,
            progressSeconds = when { position == null -> parsed.metadata.progressSeconds; position == 100.0 -> -1.0
                else -> kotlin.math.round(position / 100 * duration) },
        ))
    }

    private fun memberItem(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.member(entry)
        val attribute = entry.str("attribute").toLongOrNull()
        return parsed.copy(metadata = parsed.metadata.copy(ownerName = parsed.title,
            ownerMid = parsed.arguments["mid"].orEmpty().toLongOrNull(), followed = attribute != null && attribute != 0L && attribute != 128L && attribute != -1L))
    }

    private fun groupItem(entry: JsonObject): BrowseItem {
        val parsed = BrowseParsers.folder(entry)
        val id = firstText(entry.str("tagid"), entry.str("tag_id"), entry.str("id"), parsed.id)
        val title = plainText(firstText(entry.str("name"), entry.str("title"), "分组"))
        val count = firstText(entry.str("count"), entry.str("total"))
        return parsed.copy(id = id, title = title, subtitle = if (count.isBlank()) entry.str("tip") else "${count}个内容",
            destination = if (id.isBlank()) null else "followGroups",
            arguments = if (id.isBlank()) emptyMap() else mapOf("tagid" to id, "id" to id, "name" to title), raw = entry)
    }

    private fun listPage(data: JsonObject, items: List<BrowseItem>, request: BrowseRequest, size: Int = PAGE_SIZE): BrowsePage {
        val page = BrowsePaging.page(data, items, request.page, size, previousCursor = request.cursor)
        return page.copy(hasMore = items.isNotEmpty() && page.hasMore, advancePage = items.isNotEmpty(), totalResults = totalResults(data))
    }

    private fun memberObjects(data: JsonObject): List<JsonObject> =
        BrowseParsers.objects(data, "list").ifEmpty { BrowseParsers.objects(data, "items") }

    private fun totalResults(data: JsonObject): Int? =
        firstText(data.str("total"), data.str("count"), data.str("numResults"), data.obj("page").str("count"))
            .toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()

    private companion object {
        const val PAGE_SIZE = 20
        const val VIDEO_PAGE_SIZE = 30
        val VIDEO_ORDERS = setOf("pubdate", "click", "stow")
    }
}

private fun positiveId(value: String, message: String): Long =
    value.trim().toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException(message)

private fun memberDuration(text: String): Long {
    val parts = text.trim().split(':')
    if (parts.size !in 2..3) return text.trim().toLongOrNull() ?: 0L
    var total = 0L
    for (part in parts) total = total * 60 + (part.toLongOrNull() ?: return 0L)
    return total
}

