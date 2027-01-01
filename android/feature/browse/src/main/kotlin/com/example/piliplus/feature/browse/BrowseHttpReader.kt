package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.NetworkSession
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.brotli.dec.BrotliInputStream

/** Retain the real role identity even when the app endpoint must not manage its cookies. */
internal data class BrowseRequestAccount(val session: NetworkSession)

/**
 * Uses the shared transport and WBI cache, but not BiliApiClient's browser-only Origin default.
 * The account is bound once, before parameters, headers and response cookie handling are chosen.
 */
internal class BrowseHttpReader(private val api: BiliApiClient, private val clockSeconds: () -> Long) {
    suspend fun anonymousRedirect(url: String): String? {
        val endpoint = url.toHttpUrlOrNull() ?: return null
        if (!endpoint.isHttps || endpoint.port != 443 || endpoint.username.isNotEmpty() || endpoint.password.isNotEmpty() ||
            endpoint.host != "b23.tv" && endpoint.host != "bilibili.com" && !endpoint.host.endsWith(".bilibili.com")) return null
        val headClient = api.httpClient.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES).build()
        val request = Request.Builder().url(endpoint).head()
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
        return if (location.startsWith("http")) location else request.url.resolve(location)?.toString()
    }

    suspend fun get(
        path: String,
        parameters: (NetworkSession, String) -> Map<String, Any?>,
        wbi: Boolean = false,
        appSigned: Boolean = false,
        headers: suspend (NetworkSession, String) -> Map<String, String>,
    ): JsonObject {
        val endpoint = (if (path.startsWith("https://")) path else BiliHttp.apiBaseUrl + path).toHttpUrl()
        val url = endpoint.toString()
        val account = api.session.bind(url)
        val query = parameters(account, url)
        val values = when {
            appSigned -> AppSigner.signEntries(query.toMutableMap().apply {
                if (!containsKey("access_key")) account.accessKeyFor(url)?.takeIf(String::isNotEmpty)?.let {
                    put("access_key", it)
                }
            }, clockSeconds())
            wbi -> api.signWbi(query).toList()
            else -> query.mapNotNull { (key, value) -> value?.let { key to it.toString() } }
        }
        val appEndpoint = endpoint.host == "app.bilibili.com"
        val transportAccount = if (appEndpoint) object : NetworkSession by account {
            override fun bind(url: String): NetworkSession = this
            override fun cookieHeader(url: String): String? = null
            override fun onCookies(url: String, cookies: List<okhttp3.Cookie>) = Unit
        } else account
        val request = Request.Builder()
            .url(endpoint.newBuilder().apply { values.forEach { (key, value) -> addQueryParameter(key, value) } }.build())
            .tag(NetworkSession::class.java, transportAccount)
            .tag(BrowseRequestAccount::class.java, BrowseRequestAccount(account))
            .header("Accept-Encoding", "br,gzip")
            .apply {
                headers(account, url).forEach { (key, value) -> header(key, value) }
                if (!appEndpoint) header("Cookie", account.cookieHeader(url).orEmpty())
            }.get().build()
        return execute(request, account)
    }

    suspend fun post(
        path: String, parameters: (NetworkSession, String) -> Map<String, Any?>,
        headers: (NetworkSession, String) -> Map<String, String>,
        json: JsonObject? = null,
    ): JsonObject {
        val endpoint = (BiliHttp.apiBaseUrl + path).toHttpUrl()
        val url = endpoint.toString()
        val account = api.session.bind(url)
        val fields = parameters(account, url)
        val body = if (json == null) FormBody.Builder().apply {
            fields.forEach { (key, value) -> if (value != null) add(key, value.toString()) }
        }.build() else json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val target = if (json == null) endpoint else endpoint.newBuilder().apply {
            fields.forEach { (key, value) -> if (value != null) addQueryParameter(key, value.toString()) }
        }.build()
        val request = Request.Builder().url(target)
            .tag(NetworkSession::class.java, account)
            .tag(BrowseRequestAccount::class.java, BrowseRequestAccount(account))
            .header("Accept-Encoding", "br,gzip")
            .header("Cookie", account.cookieHeader(url).orEmpty())
            .apply { headers(account, url).forEach { (key, value) -> header(key, value) } }
            .post(body).build()
        return execute(request, account)
    }

    private suspend fun execute(request: Request, account: NetworkSession): JsonObject =
        withContext(Dispatchers.IO) {
            val response = api.httpClient.newCall(request).readResponse()
            val envelope = try {
                Json.parseToJsonElement(decodeBrowseResponse(response.bytes, response.encoding).toString(Charsets.UTF_8)) as? JsonObject
            } catch (failure: Exception) {
                throw ApiException(if (response.successful) -32700 else response.code, "服务器返回了无效 JSON", cause = failure)
            } ?: throw ApiException(if (response.successful) -32700 else response.code, "服务器返回格式错误")
            val code = (envelope["code"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?: throw ApiException(-32700, "服务器返回格式错误：状态码应为整数", envelope)
            if (code == -101) account.onAuthenticationExpired()
            if (!response.successful) throw ApiException(code.takeUnless { it == 0 } ?: response.code,
                firstText(envelope.str("message"), envelope.str("msg"), "HTTP " + response.code), envelope)
            envelope
        }
}

internal fun decodeBrowseResponse(bytes: ByteArray, encoding: String): ByteArray =
    encoding.split(',').asReversed().fold(bytes) { body, name ->
        when (name.trim().lowercase(Locale.ROOT)) {
            "br" -> BrotliInputStream(ByteArrayInputStream(body)).use { it.readBytes() }
            "gzip" -> GZIPInputStream(ByteArrayInputStream(body)).use { it.readBytes() }
            "", "identity" -> body
            else -> throw IOException("不支持的响应压缩格式")
        }
    }

private data class BrowseHttpResponse(val code: Int, val successful: Boolean, val bytes: ByteArray, val encoding: String)

private suspend fun Call.readResponse(): BrowseHttpResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use {
                    BrowseHttpResponse(it.code, it.isSuccessful, it.body.bytes(), it.header("Content-Encoding").orEmpty())
                }
                continuation.resume(result)
            } catch (failure: Exception) {
                if (!continuation.isCancelled) continuation.resumeWithException(failure)
            }
        }
    })
}
