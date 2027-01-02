package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.DynamicListPage
import kotlinx.serialization.json.JsonObject

/**
 * UI/data boundary. A source must advertise only actions it actually implements.
 * Unavailable readers and actions fail visibly and supply no sample content.
 */
interface BrowseDataSource {
    val capabilities: Set<String> get() = emptySet()
    val preferences: BrowsePreferences get() = BrowsePreferences()
    fun initialReplySort(detail: Boolean): Int = if (detail) 0 else 1
    val replySettings: AppPreferences get() = AppPreferences()
    val dynamicSettings: AppPreferences get() = replySettings
    suspend fun load(request: BrowseRequest): BrowsePage
    suspend fun dynamicList(id: String, reposts: Boolean, page: Int, uidOffset: Long?, offset: String?): DynamicListPage =
        throw UnsupportedOperationException("动态列表不可用")
    suspend fun resolveDestination(item: BrowseItem, currentMid: Long?): Pair<String, Map<String, String>>? =
        item.destination?.let { it to item.arguments }
    suspend fun feedUnread(): Map<String, Long> = emptyMap()
    fun sectionIds(request: BrowseRequest): List<String> = emptyList()
    suspend fun loadSection(id: String, request: BrowseRequest): BrowseSection =
        throw UnsupportedOperationException("此内容尚未迁移")
    suspend fun perform(action: BrowseAction): BrowseActionResult =
        throw UnsupportedOperationException("此操作尚未迁移")
    companion object {
        val Unavailable: BrowseDataSource = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage =
                throw UnsupportedOperationException("浏览数据源尚未完成；当前页面不提供示例数据")
        }
    }
}

data class BrowseRequest(
    val route: String,
    val arguments: Map<String, String>,
    val filters: Map<String, String>,
    val page: Int,
    val cursor: Map<String, String>,
    val currentMid: Long?,
) {
    val parameters: Map<String, String> get() = arguments + filters
}

data class BrowseAction(
    val name: String,
    val route: String,
    val arguments: Map<String, String>,
    val item: BrowseItem? = null,
    val values: Map<String, String> = emptyMap(),
    val currentMid: Long? = null,
    val mentions: Map<String, Long> = emptyMap(),
    val pictureUris: List<String> = emptyList(),
    val syncToDynamic: Boolean = false,
    val historyRows: List<BrowseItem> = emptyList(),
    val dynamicContents: List<JsonObject> = emptyList(),
)

data class BrowseActionResult(
    val message: String,
    val refresh: Boolean = true,
    val navigation: Pair<String, Map<String, String>>? = null,
    val reply: BrowseItem? = null,
    val voteResult: BrowsePage? = null,
    val createdVote: Pair<String, String>? = null,
    val createdDynamicId: String? = null,
)
