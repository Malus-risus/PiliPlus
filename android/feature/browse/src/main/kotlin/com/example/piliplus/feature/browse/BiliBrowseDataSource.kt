package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.int
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Readers from Flutter revision 72422c23d816e7d0b227f43f8917b04a1e2c2dd2:
 * lib/http/video.dart popularSeriesList, popularSeriesOne and popularPrecious.
 * Other browse readers, mutations and their UI migration remain unfinished.
 */
class BiliBrowseDataSource(private val repository: BiliRepository) : BrowseDataSource {
    private var seriesList: List<JsonObject>? = null
    private var selectedNumber: Long? = null

    override suspend fun load(request: BrowseRequest): BrowsePage = when (
        BrowseRoutes.normalize(request.route)
    ) {
        "popularWeekly", "popularSeries" -> loadWeekly(request.arguments + request.filters)
        "popularPrecious" -> popularPrecious(request.page)
        else -> BrowseDataSource.Unavailable.load(request)
    }

    /** The source permits both a null list and an empty list; neither invents an edition. */
    suspend fun popularSeriesList(): List<JsonObject>? {
        val data = getData(
            BiliEndpoints.popularSeriesList,
            mapOf("web_location" to 333.934),
            "weekly",
            nullable = true,
        )
        val editions = data?.let { objectList(it, "list") }
        editions?.forEach {
            optionalNumber(it, "number")
            optionalText(it, "name")
        }
        seriesList = editions
        return editions
    }

    suspend fun popularSeriesOne(number: Long): BrowsePage {
        val data = requireNotNull(getData(
            BiliEndpoints.popularSeriesOne,
            mapOf("number" to number, "web_location" to 333.934),
            "weekly?num=$number",
        ))
        val config = optionalObject(data, "config")
        config?.let { optionalNumber(it, "media_id") }
        val name = config?.let { optionalText(it, "name") }
        val label = config?.let { optionalText(it, "label") }
        val reminder = optionalText(data, "reminder")
        val items = hotVideoItems(data)
        val metadata = JsonObject(data + ("series_list" to
            (seriesList?.let { JsonArray(it) } ?: JsonNull)))
        return BrowsePage(
            items = items,
            // lib/pages/popular_series/view.dart exposes refresh and edition selection, no load-more.
            hasMore = false,
            header = BrowseItem(
                id = number.toString(),
                title = name ?: "每周必看",
                subtitle = label.orEmpty(),
                content = reminder.orEmpty(),
                kind = BrowseKind.Text,
                arguments = mapOf("number" to number.toString()),
                raw = metadata,
            ),
        )
    }

    suspend fun popularPrecious(page: Int): BrowsePage {
        require(page > 0)
        val data = requireNotNull(getData(
            BiliEndpoints.popularPrecious,
            mapOf("page_size" to 100, "page" to page, "web_location" to 333.934),
            "history",
        ))
        optionalNumber(data, "media_id")
        return BrowsePage(
            items = hotVideoItems(data),
            // The source view has no load-more trigger, despite the HTTP method accepting a page.
            hasMore = false,
            header = BrowseItem(
                id = "popularPrecious",
                title = "入站必刷",
                kind = BrowseKind.Text,
                raw = data,
            ),
        )
    }

    private suspend fun loadWeekly(parameters: Map<String, String>): BrowsePage {
        if (seriesList.isNullOrEmpty()) {
            val editions = popularSeriesList()
            if (editions.isNullOrEmpty()) return BrowsePage(emptyList())
            // PopularSeriesController selects response.first.number!, never a guessed fallback.
            selectedNumber = optionalNumber(editions.first(), "number")
                ?: throw ApiException(-32700, "每周必看期数缺失", editions.first())
        }
        val number = parameters["number"]?.let {
            it.toLongOrNull() ?: throw IllegalArgumentException("每周必看期数无效")
        } ?: requireNotNull(selectedNumber)
        selectedNumber = number
        return popularSeriesOne(number)
    }

    private suspend fun getData(
        path: String,
        parameters: Map<String, Any?>,
        referer: String,
        nullable: Boolean = false,
    ): JsonObject? {
        // Reuse the bound session and WBI signer; these paths select the source's recommend role.
        val envelope = repository.api.getEnvelope(
            path,
            parameters,
            wbi = true,
            headers = mapOf(
                "User-Agent" to PC_USER_AGENT,
                "Origin" to BiliHttp.baseUrl,
                "Referer" to "${BiliHttp.baseUrl}/v/popular/$referer",
            ),
        )
        val code = envelope.int("code")
        if (code != 0) throw ApiException(code, envelope.str("message"), envelope)
        val data = envelope["data"]
        if (nullable && (data == null || data == JsonNull)) return null
        return data as? JsonObject
            ?: throw ApiException(-32700, "浏览响应 data 格式错误", envelope)
    }

    private fun optionalObject(data: JsonObject, key: String): JsonObject? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        return value as? JsonObject
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun optionalNumber(data: JsonObject, key: String): Long? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        val number = value as? JsonPrimitive
        return number?.takeUnless { it.isString }?.longOrNull
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun optionalText(data: JsonObject, key: String): String? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
    }

    private fun hotVideoItems(data: JsonObject): List<BrowseItem> =
        objectList(data, "list").orEmpty().map { item ->
            // HotVideoItemModel.fromJson constructs Owner and HotStat from required JSON maps.
            if (item["owner"] !is JsonObject || item["stat"] !is JsonObject) {
                throw ApiException(-32700, "浏览视频 owner/stat 格式错误", item)
            }
            BrowseParsers.video(item)
        }

    private fun objectList(data: JsonObject, key: String): List<JsonObject>? {
        val value = data[key]
        if (value == null || value == JsonNull) return null
        val list = value as? JsonArray
            ?: throw ApiException(-32700, "浏览响应 $key 格式错误", data)
        return list.map {
            it as? JsonObject ?: throw ApiException(-32700, "浏览响应 $key 条目格式错误", data)
        }
    }

    private companion object {
        // lib/http/browser_ua.dart BrowserUa.pc; the shared client's default UA is mobile.
        const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
    }
}
