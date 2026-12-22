package com.example.piliplus.feature.tools

import com.example.piliplus.core.network.BiliApiClient
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

internal data class ToolHttpResponse(val status: Int, val body: String, val statusMessage: String? = null) {
    fun requireSuccess(): String {
        check(status in 200..299) { when (status) {
            400 -> "请求参数错误"
            401 -> "请先登录"
            403 -> "服务器拒绝请求"
            404 -> "未找到数据"
            409 -> "数据已存在"
            429 -> "请求过于频繁，请稍后重试"
            else -> "服务器返回 HTTP $status"
        } }
        return body
    }
}

internal object ToolsHttp {
    // An independent NO_COOKIES client preserves SponsorBlock's NoAccount contract.
    private val client = BiliApiClient(client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()).httpClient

    fun httpUri(value: String): URI = URI(value).also {
        require(it.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && !it.host.isNullOrEmpty() && it.userInfo == null) {
            "请输入有效的 HTTP 或 HTTPS 地址"
        }
    }

    fun requestUrl(url: String, query: Map<String, String>): String {
        httpUri(url)
        return url.toHttpUrl().newBuilder().fragment(null).apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build().toString()
    }

    suspend fun request(
        url: String,
        method: String = "GET",
        query: Map<String, String> = emptyMap(),
        json: JSONObject? = null,
        form: Map<String, String>? = null,
        headers: Map<String, String> = emptyMap(),
        rawBody: String? = null,
        contentType: String? = null,
        followRedirects: Boolean = false,
    ): ToolHttpResponse {
        val uri = httpUri(url)
        val fullUrl = requestUrl(url, query)
        val body = json?.toString() ?: form?.entries?.joinToString("&") { encode(it.key) + "=" + encode(it.value) } ?: rawBody
        val mediaType = contentType ?: if (json != null) "application/json; charset=utf-8" else "application/x-www-form-urlencoded; charset=utf-8"
        val request = Request.Builder().url(fullUrl).header("User-Agent", "Dart/3.6 (dart:io)")
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .method(method, body?.toRequestBody(mediaType.toMediaType()) ?: if (method == "POST") byteArrayOf().toRequestBody() else null)
            .build()
        val transport = if (followRedirects) client.newBuilder().followRedirects(true).build() else client
        return suspendCancellableCoroutine { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val reply = response.use { ToolHttpResponse(it.code, it.body.string(), it.message) }
                        ToolLog.add("HTTP", method + " " + uri.host + uri.path + " → " + reply.status)
                        if (continuation.isActive) continuation.resumeWith(Result.success(reply))
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                    }
                }
            })
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
