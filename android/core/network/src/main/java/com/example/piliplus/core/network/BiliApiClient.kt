package com.example.piliplus.core.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.brotli.BrotliInterceptor

/** One injectable transport for REST, JSON publishing, multipart upload and media metadata. */
class BiliApiClient(
    val session: NetworkSession = AnonymousSession,
    client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = "https://api.bilibili.com/",
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val keyMutex = Mutex()
    @Volatile private var cachedMixinKey: String? = null
    @Volatile private var keyExpiresAt: Long = 0

    /** Exposed for Media3 and WebSocket integrations; it retains the same bound session policy. */
    val httpClient: OkHttpClient = client.newBuilder().apply {
        // Account login reuses this client; replace its session instead of nesting interceptors.
        interceptors().removeAll { it is SessionBindingInterceptor || it === BrotliInterceptor }
        networkInterceptors().removeAll { it === SessionCookieInterceptor }
    }.addInterceptor(SessionBindingInterceptor(session))
        .addNetworkInterceptor(SessionCookieInterceptor)
        .addInterceptor(BrotliInterceptor).build()

    /** Keep a multi-request screen on the account selected for its first endpoint. */
    fun boundTo(path: String): BiliApiClient =
        BiliApiClient(session.bind(resolve(path).toString()), httpClient, baseUrl, clock)

    internal fun anonymous() = BiliApiClient(AnonymousSession, httpClient, baseUrl, clock)

    suspend fun get(
        path: String,
        parameters: Map<String, Any?> = emptyMap(),
        wbi: Boolean = false,
        appSigned: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject = unwrap(getEnvelope(path, parameters, wbi, appSigned, headers))

    /** Keeps the outer status for flows such as QR login where a nonzero code is a polling state. */
    suspend fun getEnvelope(
        path: String,
        parameters: Map<String, Any?> = emptyMap(),
        wbi: Boolean = false,
        appSigned: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val endpoint = resolve(path)
        val bound = session.bind(endpoint.toString())
        val values = signed(parameters, endpoint, bound, wbi, appSigned)
        return executeJson(requestBuilder(addQuery(endpoint, values), bound, headers, appSigned).get().build())
    }

    suspend fun post(
        path: String,
        parameters: Map<String, Any?> = emptyMap(),
        wbi: Boolean = false,
        appSigned: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        query: Map<String, Any?> = emptyMap(),
    ): JsonObject = unwrap(postEnvelope(path, parameters, wbi, appSigned, headers, query))

    suspend fun postEnvelope(
        path: String,
        parameters: Map<String, Any?> = emptyMap(),
        wbi: Boolean = false,
        appSigned: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        query: Map<String, Any?> = emptyMap(),
    ): JsonObject {
        val endpoint = resolve(path)
        val bound = session.bind(endpoint.toString())
        val fields = withCsrf(parameters, bound, endpoint)
        val values = signed(fields, endpoint, bound, wbi, appSigned)
        val form = if (path == BiliEndpoints.sendLiveMsg) {
            MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                values.forEach { (key, value) -> addFormDataPart(key, value) }
            }.build()
        } else FormBody.Builder().apply { values.forEach { (key, value) -> add(key, value) } }.build()
        val url = addQuery(endpoint, parameterEntries(query))
        return executeJson(requestBuilder(url, bound, headers, appSigned).post(form).build())
    }

    suspend fun postJson(
        path: String,
        body: JsonObject,
        parameters: Map<String, Any?> = emptyMap(),
        wbi: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val endpoint = resolve(path)
        val bound = session.bind(endpoint.toString())
        val query = signed(withCsrf(parameters, bound, endpoint), endpoint, bound, wbi, false)
        val request = requestBuilder(addQuery(endpoint, query), bound, headers)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return unwrap(executeJson(request))
    }

    suspend fun upload(
        path: String,
        bytes: ByteArray,
        fileName: String,
        fieldName: String = "file",
        parameters: Map<String, Any?> = emptyMap(),
        mimeType: String = "image/jpeg",
        query: Map<String, Any?> = emptyMap(),
        expectedQueryCsrf: String? = null,
    ): JsonObject {
        val endpoint = resolve(path)
        val bound = session.bind(endpoint.toString())
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart(fieldName, fileName, bytes.toRequestBody(mimeType.toMediaType()))
        val fields = if (expectedQueryCsrf != null) parameters else withCsrf(parameters, bound, endpoint)
        stringify(fields).forEach { (key, value) -> body.addFormDataPart(key, value) }
        val url = addQuery(endpoint, parameterEntries(query))
        val target = if (expectedQueryCsrf != null) {
            check(expectedQueryCsrf.isNotBlank() && expectedQueryCsrf == bound.csrfFor(endpoint.toString())) {
                "请退出账号后重新登录"
            }
            url.newBuilder().setQueryParameter("csrf", expectedQueryCsrf).build()
        } else url
        return unwrap(executeJson(requestBuilder(target, bound, emptyMap()).post(body.build()).build()))
    }

    suspend fun raw(
        url: String,
        parameters: Map<String, Any?> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        val endpoint = resolve(if (url.startsWith("//")) "https:$url" else url)
        val bound = session.bind(endpoint.toString())
        val request = requestBuilder(addQuery(endpoint, parameterEntries(parameters)), bound, headers).get().build()
        val response = httpClient.newCall(request).awaitBytes()
        if (!response.successful) throw ApiException(response.code, "HTTP ${response.code}")
        return response.bytes
    }

    fun mediaHeaders(url: String, referer: String = "https://www.bilibili.com/"): Map<String, String> = buildMap {
        put("Referer", referer)
        put("User-Agent", BROWSER_USER_AGENT)
        session.bind(url).cookieHeader(url)?.takeIf { it.isNotBlank() }?.let { put("Cookie", it) }
    }

    fun invalidateWbiKey() {
        cachedMixinKey = null
        keyExpiresAt = 0
    }

    suspend fun signWbi(parameters: Map<String, Any?>): Map<String, String> =
        WbiSigner.sign(parameters, mixinKey(), clock())

    private suspend fun mixinKey(): String = keyMutex.withLock {
        cachedMixinKey?.takeIf { clock() < keyExpiresAt }?.let { return@withLock it }
        // nav may return -101 while still providing the anonymous WBI image keys.
        val envelope = getEnvelope("/x/web-interface/nav")
        val image = envelope.obj("data").obj("wbi_img")
        fun fileKey(url: String) = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        val imgKey = fileKey(image.string("img_url"))
        val subKey = fileKey(image.string("sub_url"))
        if (imgKey.isEmpty() || subKey.isEmpty()) throw ApiException(-1, "无法获取 WBI 签名密钥", envelope)
        WbiSigner.mixinKey(imgKey, subKey).also {
            cachedMixinKey = it
            keyExpiresAt = clock() + 6 * 60 * 60
        }
    }

    private suspend fun signed(
        parameters: Map<String, Any?>,
        endpoint: HttpUrl,
        bound: NetworkSession,
        wbi: Boolean,
        appSigned: Boolean,
    ): List<Pair<String, String>> = when {
        appSigned -> {
            val values = parameters.toMutableMap()
            if (!values.containsKey("access_key")) bound.accessKeyFor(endpoint.toString())?.let { values["access_key"] = it }
            AppSigner.signEntries(values, clock())
        }
        wbi || "/wbi/" in endpoint.encodedPath -> WbiSigner.sign(parameters, mixinKey(), clock()).toList()
        else -> parameterEntries(parameters)
    }

    private fun withCsrf(parameters: Map<String, Any?>, bound: NetworkSession, endpoint: HttpUrl): Map<String, Any?> =
        parameters.toMutableMap().apply {
            val csrf = bound.csrfFor(endpoint.toString())
            if (endpoint.encodedPath == BiliEndpoints.favVideo ||
                endpoint.encodedPath == BiliEndpoints.addFavPugv || endpoint.encodedPath == BiliEndpoints.delFavPugv ||
                endpoint.encodedPath == BiliEndpoints.replyDel || endpoint.encodedPath == BiliEndpoints.replyReport ||
                endpoint.encodedPath == BiliEndpoints.replyTop || endpoint.encodedPath == BiliEndpoints.relationMod ||
                endpoint.encodedPath == BiliEndpoints.delHistory || endpoint.encodedPath == BiliEndpoints.clearHistory ||
                endpoint.encodedPath == BiliEndpoints.pauseHistory || endpoint.encodedPath == BiliEndpoints.heartBeat ||
                endpoint.encodedPath == BiliEndpoints.toViewDel || endpoint.encodedPath == BiliEndpoints.toViewClear ||
                endpoint.encodedPath == BiliEndpoints.copyToview || endpoint.encodedPath == BiliEndpoints.moveToview ||
                endpoint.encodedPath == BiliEndpoints.removeDynamic ||
                endpoint.encodedPath == BiliEndpoints.delSysMsg ||
                endpoint.encodedPath == BiliEndpoints.liveLikeReport.toHttpUrl().encodedPath ||
                endpoint.encodedPath == BiliEndpoints.roomEntryAction.toHttpUrl().encodedPath) {
                putIfAbsent("csrf", csrf.orEmpty())
            } else if (!csrf.isNullOrEmpty()) {
                putIfAbsent("csrf", csrf)
                putIfAbsent("csrf_token", csrf)
            }
        }

    private fun resolve(path: String): HttpUrl = if (path.startsWith("http://") || path.startsWith("https://")) {
        path.toHttpUrl()
    } else baseUrl.toHttpUrl().resolve(path) ?: throw IllegalArgumentException("Invalid endpoint: $path")

    private fun addQuery(url: HttpUrl, values: List<Pair<String, String>>): HttpUrl = url.newBuilder().apply {
        values.forEach { (key, value) -> addQueryParameter(key, value) }
    }.build()

    private fun requestBuilder(
        url: HttpUrl,
        bound: NetworkSession,
        headers: Map<String, String>,
        appSigned: Boolean = false,
    ): Request.Builder = Request.Builder().url(url).tag(NetworkSession::class.java, bound)
        .header("User-Agent", if (appSigned) APP_USER_AGENT else BROWSER_USER_AGENT)
        .header("Referer", "https://www.bilibili.com/")
        .header("Origin", "https://www.bilibili.com")
        .apply { headers.forEach { (key, value) -> header(key, value) } }

    private suspend fun executeJson(request: Request): JsonObject = withContext(Dispatchers.IO) {
        val response = httpClient.newCall(request).awaitBytes()
        val text = response.bytes.toString(Charsets.UTF_8)
        val envelope = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (error: Exception) {
            throw ApiException(if (response.successful) -32700 else response.code, "服务器返回了无效 JSON", cause = error)
        } ?: throw ApiException(if (response.successful) -32700 else response.code, "服务器返回格式错误")
        val code = (envelope["code"] as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content?.takeIf { INTEGER_CODE.matches(it) }?.toIntOrNull()
        if (code == -101) response.request.tag(NetworkSession::class.java)?.onAuthenticationExpired()
        if (!response.successful) {
            throw ApiException(code ?: response.code, envelope.string("message", envelope.string("msg", "HTTP ${response.code}")), envelope)
        }
        if (code == null) {
            throw ApiException(-32700, "服务器返回格式错误：状态码应为整数", envelope)
        }
        envelope
    }

    private fun unwrap(envelope: JsonObject): JsonObject {
        val code = envelope.int("code")
        if (code != 0) throw ApiException(code, envelope.string("message", envelope.string("msg", "请求失败（$code）")), envelope)
        return when (val data: JsonElement? = envelope["data"]?.takeUnless { it == JsonNull } ?: envelope["result"]) {
            is JsonObject -> data
            is JsonArray -> JsonObject(mapOf("items" to data))
            null, JsonNull -> JsonObject(emptyMap())
            else -> JsonObject(mapOf("value" to data))
        }
    }

    companion object {
        private val INTEGER_CODE = Regex("^-?\\d+$")
        const val BROWSER_USER_AGENT = "Mozilla/5.0 (Linux; Android 10; SM-G975F) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.101 Mobile Safari/537.36"
        const val APP_USER_AGENT = "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
    }
}

private data class TransportResponse(val code: Int, val successful: Boolean, val bytes: ByteArray, val request: Request)
private data class RequestOrigin(val host: String, val scheme: String, val port: Int, val explicitCookie: String?)

private class SessionBindingInterceptor(private val session: NetworkSession) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val bound = request.tag(NetworkSession::class.java) ?: session.bind(request.url.toString())
        return chain.proceed(request.newBuilder()
            .tag(NetworkSession::class.java, bound)
            .tag(RequestOrigin::class.java, RequestOrigin(request.url.host, request.url.scheme, request.url.port, request.header("Cookie")))
            .build())
    }
}

private object SessionCookieInterceptor : Interceptor {
    private val appHost = BiliHttp.appBaseUrl.toHttpUrl().host

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val bound = checkNotNull(request.tag(NetworkSession::class.java))
        val builder = request.newBuilder().removeHeader("Cookie")
        val origin = request.tag(RequestOrigin::class.java)?.takeIf {
            it.host == request.url.host && it.scheme == request.url.scheme && it.port == request.url.port
        }
        if (origin == null) {
            builder.removeHeader("buvid").removeHeader("x-bili-mid").removeHeader("x-bili-aurora-eid")
        }
        // Flutter's App transport uses signed parameters or gRPC headers, without the account cookie jar.
        if (request.url.host == appHost || chain.call().request().url.host == appHost) {
            return chain.proceed(builder.build())
        }
        val explicitCookie = origin?.explicitCookie
        if (explicitCookie != null) builder.header("Cookie", explicitCookie)
        else bound.cookieHeader(request.url.toString())?.takeIf(String::isNotBlank)?.let { builder.header("Cookie", it) }
        val response = chain.proceed(builder.build())
        Cookie.parseAll(response.request.url, response.headers).takeIf { it.isNotEmpty() }?.let {
            bound.onCookies(response.request.url.toString(), it)
        }
        return response
    }
}

private suspend fun Call.awaitBytes(): TransportResponse = awaitResponse {
    TransportResponse(it.code, it.isSuccessful, it.body.bytes(), it.request)
}

/** Keep cancellation connected until the body and any protocol trailers have been read. */
suspend fun <T> Call.awaitResponse(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(error)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use {
                    if (!continuation.isActive) return
                    read(it)
                }
                continuation.resumeWith(Result.success(result))
            } catch (error: Exception) {
                if (!continuation.isCancelled) continuation.resumeWithException(error)
            }
        }
    })
}
