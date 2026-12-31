package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Request
import okhttp3.Response

internal data class BrowseArticlePage(
    val resolvedId: Long,
    val resolvedType: String,
    val commentId: Long,
    val commentType: Int,
    val read: ReadArticleDetail? = null,
    val opus: OpusArticleDetail? = null,
    val viewInfo: ArticleViewInfo? = null,
    val stats: OpusArticleStat? = null,
) {
    val author get() = read?.author ?: opus?.author
    // Flutter prefers the content response title, then uses viewinfo as a fallback.
    val title get() = opus?.title ?: read?.title ?: viewInfo?.title
    val cover get() = read?.cover ?: viewInfo?.cover
}

/** Flutter creates the action stats on a successful viewinfo response even when its stats are absent. */
internal data class ArticleViewInfo(
    val title: String?,
    val cover: String?,
    val stats: OpusArticleStat,
)

internal class BrowseArticleSource(
    repository: BiliRepository,
    private val showDynActionBar: () -> Boolean = { true },
    private val historyApi: (() -> BiliApiClient?)? = null,
) {
    private val reader = BrowseHttpReader(repository.api) { System.currentTimeMillis() / 1000 }
    private val headClient = repository.api.httpClient.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES).build()

    suspend fun load(id: Long, type: String, onContent: suspend (BrowseArticlePage) -> Unit = {}): BrowseArticlePage {
        require(id > 0) { "专栏标识无效" }
        val loadStats = showDynActionBar()
        val content = when (type) {
            "read" -> probeOpusId(id)?.let { loadOpus(it) } ?: loadRead(id)
            "opus" -> loadOpus(id)
            else -> throw IllegalArgumentException("专栏类型无效")
        }
        val page = content.copy(stats = content.opus?.stat.takeIf { loadStats })
        // Flutter publishes the content while viewinfo is still pending.
        onContent(page)
        if (!loadStats || page.stats != null) return page
        val info = optionalViewInfo(page.commentId) ?: return page
        return page.copy(viewInfo = info, stats = info.stats)
    }

    suspend fun loadViewInfo(commentId: Long): ArticleViewInfo {
        val data = getSigned(BiliEndpoints.articleInfo, mapOf(
            "id" to commentId, "mobi_app" to "pc", "from" to "web", "gaia_source" to "main_web",
        ))
        val stats = data["stats"] as? JsonObject
        fun count(key: String) = (stats?.get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val likes = count("like")
        return ArticleViewInfo(
            title = (data["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            cover = ((data["origin_image_urls"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)
                ?.takeIf { it.isString }?.content,
            stats = OpusArticleStat(
                comment = ArticleStatCount(count("reply"), null),
                forward = ArticleStatCount(count("share"), null),
                like = ArticleStatCount(likes, likes == 1L),
                favorite = ArticleStatCount(count("favorite"), (data["favorite"] as? JsonPrimitive)
                    ?.takeUnless { it.isString }?.booleanOrNull),
            ),
        )
    }

    suspend fun setFavorite(page: BrowseArticlePage, favorite: Boolean) {
        if (page.resolvedType == "read") {
            val path = if (favorite) BiliEndpoints.addFavArticle else BiliEndpoints.delFavArticle
            reader.postAction(path, mapOf("id" to page.commentId))
        } else {
            reader.postAction(BiliEndpoints.communityAction, json = buildJsonObject {
                putJsonObject("entity") {
                    put("object_id_str", page.resolvedId.toString())
                    putJsonObject("type") { put("biz", 2) }
                }
                put("action", if (favorite) 3 else 4)
            })
        }
    }

    suspend fun setLike(page: BrowseArticlePage, liked: Boolean) {
        reader.postAction(BiliEndpoints.thumbDynamic, referer = BiliHttp.dynamicShareBaseUrl, json = buildJsonObject {
            put("dyn_id_str", page.opus?.idStr ?: page.read?.dynIdStr)
            put("up", if (liked) 1 else 2)
            put("spmid", "333.1365.0.0")
        })
    }

    suspend fun reportHistory(commentId: Long) {
        val api = historyApi?.invoke() ?: return
        BrowseHttpReader(api) { System.currentTimeMillis() / 1000 }
            .postAction(BiliEndpoints.historyReport, mapOf("aid" to commentId, "type" to 5))
    }

    private suspend fun BrowseHttpReader.postAction(
        path: String,
        fields: Map<String, Any?> = emptyMap(),
        json: JsonObject? = null,
        referer: String = BiliHttp.baseUrl,
    ) {
        val envelope = post(path, parameters = { account, url ->
            fields + ("csrf" to account.csrfFor(url).orEmpty())
        }, headers = { account, url ->
            BiliBrowseDataSource.headers(browseAccountMetadata(account, url)) + ("Referer" to referer)
        }, json = json)
        BiliBrowseDataSource.checkCode(envelope)
    }

    private suspend fun loadRead(id: Long): BrowseArticlePage {
        val data = getSigned(BiliEndpoints.articleView, mapOf(
            "id" to id, "gaia_source" to "main_web", "web_location" to "333.976",
        ))
        val detail = parseReadArticleDetail(data)
        return BrowseArticlePage(id, "read", id, 12, read = detail)
    }

    private suspend fun loadOpus(id: Long): BrowseArticlePage {
        val data = getSigned(BiliEndpoints.opusDetail, mapOf(
            "timezone_offset" to "-480", "features" to OPUS_FEATURES, "id" to id,
        ))
        val detail = parseOpusArticleDetail(data)
        detail.fallbackId?.let { fallback ->
            val readId = fallback.toLongOrNull() ?: throw ApiException(-32700, "专栏回退标识无效", data)
            return loadRead(readId)
        }
        val basic = detail.basic ?: throw ApiException(-32700, "专栏评论信息缺失", data)
        val commentId = basic.commentIdStr?.toLongOrNull() ?: throw ApiException(-32700, "专栏评论标识无效", data)
        val commentType = basic.commentType ?: throw ApiException(-32700, "专栏评论类型无效", data)
        return BrowseArticlePage(id, "opus", commentId, commentType, opus = detail)
    }

    private suspend fun optionalViewInfo(commentId: Long): ArticleViewInfo? = try {
        loadViewInfo(commentId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun getSigned(path: String, parameters: Map<String, Any?>): JsonObject {
        val envelope = reader.get(path, { _, _ -> parameters }, wbi = true) { account, url ->
            BiliBrowseDataSource.headers(browseAccountMetadata(account, url))
        }
        BiliBrowseDataSource.checkCode(envelope)
        return envelope["data"] as? JsonObject ?: throw ApiException(-32700, "专栏响应 data 格式错误", envelope)
    }

    private suspend fun probeOpusId(id: Long): Long? {
        val url = "${BiliHttp.baseUrl}/read/cv$id/"
        val request = Request.Builder().url(url).head()
            .tag(NetworkSession::class.java, AnonymousSession)
            .header("Accept-Encoding", "br,gzip")
            .apply {
                BiliBrowseDataSource.headers(browseAccountMetadata(AnonymousSession, url))
                    .forEach { (key, value) -> header(key, value) }
            }.build()
        val location = suspendCancellableCoroutine<String?> { continuation ->
            val call = headClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

                override fun onResponse(call: Call, response: Response) {
                    val target = response.use { if (it.code in 200..399) it.headers("Location").firstOrNull() else null }
                    continuation.resume(target)
                }
            })
        } ?: return null
        val target = if (location.startsWith("http")) location else request.url.resolve(location)?.toString()
        return target?.let { REDIRECT_ID.find(it)?.groupValues?.get(1)?.toLongOrNull() }
    }

    private companion object {
        val REDIRECT_ID = Regex("/([0-9]+)")
        const val OPUS_FEATURES = "onlyfansVote,onlyfansAssetsV2,onlyfansOpusCard,decorationCard,htmlNewStyle," +
            "ugcDelete,editable,opusPrivateVisible,opusTribeeApprovedThread,opusTribeeRejectThread," +
            "opusTribeeFeatured,opusTribeeModifyCategory,opusTribeeRemoveThread,opusTribeeCoin,tribeeEdit," +
            "avatarAutoTheme,avatarTypeOpus,sunflowerStyle,articleEnhance,cardsEnhance,eva3CardOpus," +
            "eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"
    }
}
