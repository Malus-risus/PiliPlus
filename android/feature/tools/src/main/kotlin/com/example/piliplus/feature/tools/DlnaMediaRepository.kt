package com.example.piliplus.feature.tools

import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.asObject
import com.example.piliplus.core.network.string
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Resolve the first TV segment in the player ViewModel before navigating, or pass its IDs to /dlna. */
class DlnaMediaRepository(private val repository: BiliRepository, private val settings: SettingsRepository? = null) {
    suspend fun resolve(cid: Long, aid: Long? = null, epId: Long? = null, qn: Int = 80): String? {
        require(cid > 0 && (epId ?: aid ?: 0L) > 0 && qn > 0)
        val endpoint = "https://api.bilibili.com" + BiliEndpoints.tvPlayUrl
        val api = repository.api
        val session = api.session.bind(endpoint)
        val client = BiliApiClient(session, api.httpClient.newBuilder().followRedirects(false).build())
        val params = buildMap<String, Any> {
            session.accessKeyFor(endpoint)?.takeIf(String::isNotBlank)?.let {
                put("access_key", it)
                put("mobile_access_key", it)
            }
            put("actionKey", "appkey")
            put("cid", cid)
            put("fourk", 1)
            put("is_proj", 1)
            put("object_id", requireNotNull(epId ?: aid))
            put("mobi_app", "android")
            put("platform", "android")
            put("playurl_type", if (epId != null) 2 else 1)
            put("protocol", 0)
            put("qn", qn)
        }
        val data = client.get(BiliEndpoints.tvPlayUrl, params, appSigned = true)
        settings?.ready?.first { it }
        return dlnaMediaUrl(data, settings?.preferences?.value?.string("CDNService").orEmpty())
    }
}

private val mirror = Regex("""^https?://(?:upos-\w+-(?!302)\w+|(?:upos|proxy)-tf-[^/]+)\.(?:bilivideo|akamaized)\.(?:com|net)/upgcxcode""")
private val resource = Regex("""^https?://(?:(?:\d{1,3}\.){3}\d{1,3}|[^/]+\.mcdn\.bilivideo\.(?:com|cn|net))(?::\d{1,5})?/v\d/resource""")
private const val akamai = "upos-hz-mirrorakam.akamaized.net"

private fun mirrorHost(service: String): String? = when (service) {
    "tf_hw", "tf_tx" -> "upos-tf-all-${service.removePrefix("tf_")}.bilivideo.com"
    "hk_bcache" -> "cn-hk-eq-bcache-01.bilivideo.com"
    "ali", "alib", "alio1", "cos", "cosb", "coso1", "hw", "hwb", "hwo1", "hw_08c", "hw_08h", "hw_08ct",
    "aliov", "cosov", "hwov" -> "upos-sz-mirror${service.removePrefix("hw_")}.bilivideo.com"
    else -> null
}

private fun URI.withCdnHost(host: String): String {
    val port = if (scheme.equals("https", ignoreCase = true)) "" else ":443"
    // Keep the encoded path and signed query unchanged.
    return "$scheme://$host$port" + toString().substringAfter("://$rawAuthority")
}

internal fun dlnaMediaUrl(data: JsonObject, service: String = "backupUrl"): String? {
    val first = data.array("durl").firstOrNull().asObject()
    val urls = (listOf(first.string("url")) + first.array("backup_url").mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
        .filter { runCatching { ToolsHttp.httpUri(it) }.isSuccess }
    if (urls.isEmpty()) return null
    if (service == "baseUrl") return urls.first()
    if (service == "akamai") return urls.firstOrNull { URI(it).host == akamai } ?: urls.first()
    val host = mirrorHost(service)
    var fallback: String? = null
    var mcdn: String? = null
    for (url in urls) {
        val uri = URI(url)
        if (mirror.containsMatchIn(url) && url.toHttpUrl().queryParameter("os") != "mcdn") {
            return if (host == null) url else uri.withCdnHost(host)
        }
        when {
            resource.containsMatchIn(url) -> mcdn = url
            "/upgcxcode/" in url -> fallback = url
            uri.host == "szbdyd.com" || uri.host.endsWith(".szbdyd.com") -> {
                val source = url.toHttpUrl().queryParameter("xy_usource")?.takeIf {
                    it.matches(Regex("[A-Za-z0-9.-]+\\.bilivideo\\.com"))
                } ?: host ?: uri.host
                return "https://$source" + url.substringAfter(uri.rawAuthority)
            }
        }
    }
    fallback?.let { return URI(it).withCdnHost(host ?: "upos-sz-mirrorali.bilivideo.com") }
    mcdn?.let { return "https://proxy-tf-all-ws.bilivideo.com?url=" + URLEncoder.encode(it, "UTF-8") }
    return urls.last()
}
