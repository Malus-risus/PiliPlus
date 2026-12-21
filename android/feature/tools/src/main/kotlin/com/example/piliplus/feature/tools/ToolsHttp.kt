package com.example.piliplus.feature.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

internal data class ToolHttpResponse(val status: Int, val body: String) {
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
    fun httpUri(value: String): URI = URI(value).also {
        require(it.scheme in setOf("http", "https") && !it.host.isNullOrEmpty() && it.userInfo == null) { "请输入有效的 HTTP 或 HTTPS 地址" }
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
    ): ToolHttpResponse = withContext(Dispatchers.IO) {
        val uri = httpUri(url)
        val encoded = query.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        val fullUrl = uri.toString() + if (encoded.isEmpty()) "" else (if (uri.rawQuery == null) "?" else "&") + encoded
        val connection = httpUri(fullUrl).toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "PiliPlus/Android-Compose")
            headers.forEach(connection::setRequestProperty)
            val body = json?.toString() ?: form?.entries?.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" } ?: rawBody
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType ?: if (json != null) "application/json; charset=utf-8" else "application/x-www-form-urlencoded; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            ToolLog.add("HTTP", "$method ${uri.host}${uri.path} → $status")
            ToolHttpResponse(status, response)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
