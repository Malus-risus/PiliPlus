package com.example.piliplus.feature.tools

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ToolsImageProvider : FileProvider()

private class ToolImages(private val context: Context) : ViewModel() {
    private val busy = MutableStateFlow(false)
    val saving = busy.asStateFlow()
    private val results = Channel<Result<Uri?>>(Channel.BUFFERED)
    val events = results.receiveAsFlow()

    fun write(share: Boolean, name: String, image: suspend () -> ImageBitmap) {
        if (!busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val bitmap = image().asAndroidBitmap()
                val uri = withContext(Dispatchers.IO) {
                    val source = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
                    if (share) {
                        val dir = File(context.cacheDir, "tools-share")
                        check(dir.isDirectory || dir.mkdirs())
                        dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000 }?.forEach { it.delete() }
                        val file = File.createTempFile("PiliPlus-", ".png", dir)
                        file.outputStream().use { check(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        FileProvider.getUriForFile(context, context.packageName + ".tools.image", file)
                    } else {
                        save(source, name)
                        null
                    }
                }
                results.send(Result.success(uri))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { results.send(Result.failure(e)) }
            finally { busy.value = false }
        }
    }

    @Suppress("DEPRECATION")
    private fun save(bitmap: Bitmap, name: String) {
        require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PiliPlus")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PiliPlus")
                check(folder.isDirectory || folder.mkdirs())
                val target = File(folder, name)
                put(MediaStore.Images.Media.DATA, if (!target.exists()) target.absolutePath else File(folder, "${UUID.randomUUID()}.png").absolutePath)
            }
        }
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            if (Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null) > 0)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}

@Composable
internal fun imageAction(
    key: String, name: String, onSuccess: () -> Unit = {}, image: suspend () -> ImageBitmap,
): (Boolean) -> Unit {
    val write = rememberImageWriter(key, onSuccess)
    return { share -> write(share, name, image) }
}

@Composable
fun rememberImageWriter(key: String, onSuccess: () -> Unit = {}): (Boolean, String, suspend () -> ImageBitmap) -> Unit {
    val context = LocalContext.current
    val app = context.applicationContext
    val model = viewModel<ToolImages>(key = "image:$key") { ToolImages(app) }
    val saving by model.saving.collectAsStateWithLifecycle()
    ToolEvents(model.events) { result ->
        val uri = result.getOrNull()
        if (result.isFailure) context.notice("保存失败")
        else if (uri == null) { context.notice("保存成功"); onSuccess() }
        else runCatching {
            val intent = Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, null))
            onSuccess()
        }.onFailure { context.notice("分享失败") }
    }
    var pending by remember(model) { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val save = pending
        pending = null
        if (allowed) save?.invoke() else context.notice("未授予存储权限")
    }
    return { share, name, image ->
        if (!saving && pending == null) {
            if (!share && Build.VERSION.SDK_INT < 29 &&
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                pending = { model.write(false, name, image) }
                permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else model.write(share, name, image)
        }
    }
}

internal class CoverRepository {
    private val client = BiliApiClient()
    suspend fun image(url: String): ImageBitmap = withContext(Dispatchers.IO) {
        ToolsHttp.httpUri(url)
        val bytes = client.raw(url)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth.toLong() * options.outHeight in 1..24_000_000L)
        checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).asImageBitmap()
    }
}
