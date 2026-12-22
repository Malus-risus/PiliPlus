package com.example.piliplus.feature.settings

import android.content.Context
import android.os.Build
import coil3.SingletonImageLoader
import com.example.piliplus.core.data.JsonBackup
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal data class AboutRelease(val tag: String, val description: String, val createdAt: Long, val downloadUrl: String)

internal class AboutServices(private val context: Context) {
    private val updateClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()

    suspend fun latestRelease(): AboutRelease {
        val request = Request.Builder()
            .url("https://api.github.com/repos/bggRGjQaUbCoE/PiliPlus/releases")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .build()
        val text = updateClient.newCall(request).awaitText()
        return withContext(Dispatchers.Default) {
            val release = (Json.parseToJsonElement(text) as? JsonArray)?.firstOrNull() as? JsonObject
                ?: throw IOException("检查更新失败，GitHub接口未返回数据，请检查网络")
            val created = Instant.parse(release.text("created_at")).epochSecond
            val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
            val asset = (release["assets"] as? JsonArray)?.filterIsInstance<JsonObject>()?.firstOrNull {
                abi.isNotEmpty() && it.text("name").contains(abi)
            }
            val download = asset?.text("browser_download_url")?.takeIf { it.startsWith("https://") }
                ?: "$SOURCE_CODE_URL/releases/latest"
            AboutRelease(release.text("tag_name"), release.text("body"), created, download)
        }
    }

    suspend fun cacheSize(): String = withContext(Dispatchers.IO) {
        val directory = context.cacheDir.toPath()
        val bytes = if (!Files.exists(directory)) 0L else Files.walk(directory).use { paths ->
            paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
        }
        formatCacheSize(bytes)
    }

    suspend fun clearImageCache() = withContext(Dispatchers.IO) {
        val imageLoader = SingletonImageLoader.get(context)
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
        val directory = context.cacheDir.toPath()
        if (Files.exists(directory)) {
            // Files.walk does not follow links; keep the cache root and delete only its contents.
            Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { if (it != directory) Files.deleteIfExists(it) }
            }
        }
    }
}

internal fun formatCacheSize(bytes: Long): String {
    val units = listOf("B", "K", "M", "G", "T", "P")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit += 1 }
    return String.format(Locale.ROOT, "%.2f%s", value, units[unit])
}

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.content.orEmpty()

private suspend fun Call.awaitText(): String = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            if (!continuation.isCancelled) continuation.resumeWith(Result.failure(error))
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val text = response.use {
                    if (!it.isSuccessful) throw IOException("检查更新失败，GitHub接口未返回数据，请检查网络")
                    JsonBackup.readText(it.body.byteStream())
                }
                if (!continuation.isCancelled) continuation.resumeWith(Result.success(text))
            } catch (error: Exception) {
                if (!continuation.isCancelled) continuation.resumeWith(Result.failure(error))
            }
        }
    })
}
