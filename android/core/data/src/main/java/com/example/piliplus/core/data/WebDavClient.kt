package com.example.piliplus.core.data

import java.io.IOException
import java.io.StringReader
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.xml.sax.InputSource

internal object WebDavPaths {
    fun validate(config: WebDavConfig, allowEmptyUri: Boolean = false): WebDavConfig {
        val normalized = config.copy(uri = config.uri.trim(), directory = config.directory.ifBlank { "/" })
        require(normalized.uri.length <= 4_096 && normalized.directory.length <= 1_024) { "WebDAV 地址或路径过长" }
        require(normalized.username.length <= 512 && normalized.password.length <= 4_096) { "WebDAV 登录信息过长" }
        require(!normalized.username.contains(':')) { "WebDAV 用户名不能包含冒号" }
        directorySegments(normalized.directory)
        if (allowEmptyUri && normalized.uri.isEmpty()) return normalized
        baseUrl(normalized)
        return normalized
    }

    fun directories(config: WebDavConfig): List<HttpUrl> {
        val base = baseUrl(config)
        val builder = base.newBuilder()
        if (!base.encodedPath.endsWith('/')) builder.addPathSegment("")
        return buildList {
            add(builder.build())
            (directorySegments(config.directory) + "PiliPlus").forEach { segment ->
                builder.addPathSegment(segment).addPathSegment("")
                add(builder.build())
            }
        }
    }

    fun file(config: WebDavConfig, device: WebDavDevice = WebDavDevice.PHONE): HttpUrl =
        directories(config).last().newBuilder().addPathSegment(device.fileName).build()

    private fun baseUrl(config: WebDavConfig): HttpUrl {
        val base = config.uri.toHttpUrlOrNull() ?: throw IllegalArgumentException("请输入有效的 HTTP 或 HTTPS WebDAV 地址")
        require(base.username.isEmpty() && base.password.isEmpty() && base.query == null && base.fragment == null) {
            "地址不能包含用户名、密码、查询参数或片段；请单独填写登录信息"
        }
        return base
    }

    private fun directorySegments(directory: String): List<String> {
        require(!directory.contains('\\') && !directory.contains('\u0000')) { "WebDAV 路径应使用斜杠分隔" }
        return directory.split('/').filter { it.isNotEmpty() }.also { segments ->
            require(segments.none { it == "." || it == ".." }) { "WebDAV 路径不能包含 . 或 .." }
        }
    }
}

/** Uses a dedicated client with no Bilibili session or signing. */
internal class WebDavClient(client: OkHttpClient = OkHttpClient()) {
    private val client = client.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun ensureDirectory(config: WebDavConfig) {
        val directories = WebDavPaths.directories(WebDavPaths.validate(config))
        requireCollection(config, directories.first())
        directories.drop(1).forEach { directory ->
            val alreadyExists = execute(request(config, directory).method("MKCOL", null).build()) { response ->
                when (response.code) {
                    200, 201, 204 -> false
                    405 -> true
                    else -> throw httpError(response, "创建备份目录")
                }
            }
            if (alreadyExists) requireCollection(config, directory)
        }
    }

    suspend fun upload(config: WebDavConfig, text: String, device: WebDavDevice = WebDavDevice.PHONE) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val request = request(config, WebDavPaths.file(WebDavPaths.validate(config), device))
            .put(bytes.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        execute(request) { response ->
            if (response.code !in setOf(200, 201, 204)) throw httpError(response, "上传设置备份")
        }
    }

    suspend fun download(config: WebDavConfig, device: WebDavDevice = WebDavDevice.PHONE): String =
        execute(request(config, WebDavPaths.file(WebDavPaths.validate(config), device)).get().build()) { response ->
            if (response.code != 200) throw httpError(response, "读取设置备份")
            val body = response.body ?: throw IOException("WebDAV 备份响应为空")
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            InputStreamReader(body.byteStream(), decoder).use { it.readText() }
        }

    suspend fun remove(config: WebDavConfig, device: WebDavDevice = WebDavDevice.PHONE) {
        execute(request(config, WebDavPaths.file(WebDavPaths.validate(config), device)).delete().build()) { response ->
            if (response.code !in 200..299) throw httpError(response, "删除设置备份")
        }
    }

    private suspend fun requireCollection(config: WebDavConfig, directory: HttpUrl) {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val request = request(config, directory).header("Depth", "0")
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        execute(request) { response ->
            if (response.code != 207) throw httpError(response, "检查 WebDAV 目录")
            val text = response.body?.byteStream()?.use { JsonBackup.readText(it, 64 * 1_024) }
                ?: throw IOException("WebDAV 目录响应为空")
            require(isCollection(text, directory)) { "服务器没有确认指定路径是 WebDAV 目录" }
        }
    }

    private fun request(config: WebDavConfig, url: HttpUrl): Request.Builder = Request.Builder().url(url)
        .header("Accept-Charset", "utf-8").apply {
            if (config.username.isNotEmpty() || config.password.isNotEmpty()) {
                header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
            }
        }

    private fun httpError(response: Response, action: String): IOException {
        val detail = when (response.code) {
            401 -> "用户名或密码错误"
            403 -> "服务器拒绝访问，请检查权限"
            404 -> "目标地址、目录或备份文件不存在"
            409 -> "父目录不存在或不是目录"
            in 300..399 -> "服务器返回重定向，请填写最终 WebDAV 地址"
            else -> "HTTP ${response.code}"
        }
        return IOException("$action 失败：$detail")
    }

    private suspend fun <T> execute(request: Request, transform: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!continuation.isActive) return
                        val value = transform(it)
                        if (continuation.isActive) continuation.resume(value)
                    }
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }

    private fun isCollection(text: String, expected: HttpUrl): Boolean {
        require(!text.contains("<!DOCTYPE", ignoreCase = true) && !text.contains("<!ENTITY", ignoreCase = true)) {
            "WebDAV 目录响应不能包含 DTD 或实体声明"
        }
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        val root = parser.parse(InputSource(StringReader(text))).documentElement
        if (root.namespaceURI != "DAV:" || root.localName != "multistatus") return false
        for (response in root.davChildren("response")) {
            val href = response.davChildren("href").firstOrNull()?.textContent?.trim() ?: continue
            val actual = expected.resolve(href) ?: continue
            if (actual.scheme != expected.scheme || actual.host != expected.host || actual.port != expected.port ||
                actual.pathSegments.dropLastWhile { it.isEmpty() } != expected.pathSegments.dropLastWhile { it.isEmpty() }) continue
            for (property in response.davChildren("propstat")) {
                val status = property.davChildren("status").firstOrNull()?.textContent.orEmpty().trim()
                if (!Regex("^HTTP/\\S+\\s+200(?:\\s|$)").containsMatchIn(status)) continue
                if (property.davChildren("prop").any { prop ->
                    prop.davChildren("resourcetype").any { it.davChildren("collection").isNotEmpty() }
                }) return true
            }
        }
        return false
    }

    private fun Element.davChildren(name: String): List<Element> = buildList {
        val children = childNodes
        for (index in 0 until children.length) {
            val child = children.item(index) as? Element ?: continue
            if (child.namespaceURI == "DAV:" && child.localName == name) add(child)
        }
    }
}
