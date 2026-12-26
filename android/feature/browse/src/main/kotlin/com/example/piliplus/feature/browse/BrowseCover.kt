package com.example.piliplus.feature.browse

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliApiClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.net.URLConnection
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A distinct manifest component avoids colliding with the host's own FileProvider. */
class BrowseCoverFileProvider : FileProvider()

internal fun newReplyImage(context: Context, extension: String): File {
    val folder = File(context.cacheDir, "browse-covers")
    check(folder.isDirectory || folder.mkdirs()) { "无法保存截图" }
    return File.createTempFile("reply-", extension, folder)
}

internal fun replyImageUri(context: Context, file: File): String =
    FileProvider.getUriForFile(context, context.packageName + ".browse.cover", file).toString()

internal fun cacheReplyFrame(context: Context, bitmap: android.graphics.Bitmap): File {
    val file = newReplyImage(context, ".png")
    try {
        file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) { "无法保存截图" } }
        return file
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}

internal data class BrowseCoverShare(val uri: String, val mime: String)

internal fun BrowseCoverShare.launch(context: Context, label: String) {
    val image = Uri.parse(uri)
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, image)
        clipData = ClipData.newRawUri(label, image)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "分享"))
}

private data class BrowseCoverState(
    val busy: Boolean = false, val error: String? = null,
    val saved: Boolean = false, val share: BrowseCoverShare? = null,
)

internal fun replyPictureName(url: String): String {
    require(replyImage(url) == url) { "图片链接无效" }
    val uri = URI(url)
    val path = uri.path
    require(path.count { it == '/' } == uri.rawPath.count { it == '/' } &&
        '\\' !in path && path.split('/').none { it == ".." || it == "." }) { "图片路径无效" }
    return path.substringAfterLast('/')
}

internal fun replyPictureFile(name: String, extension: String): String {
    val suffix = name.substringAfterLast('.', "").lowercase()
    val result = if (suffix == extension || (extension == "jpg" && suffix == "jpeg")) name else "$name.$extension"
    return if (name.isNotBlank() && !name.startsWith('.') && result.toByteArray().size <= 255 &&
        name.none { it.isISOControl() || it in "<>:\"/\\|?*" }) result else "PiliPlus_${UUID.randomUUID()}.$extension"
}

internal class BrowseCoverRepository(private val context: Context, private val api: BiliApiClient) {
    private data class Image(val bytes: ByteArray, val mime: String, val extension: String)

    private suspend fun image(url: String): Image {
        require(url.startsWith("https://") || url.startsWith("http://")) { "封面链接无效" }
        val bytes = api.raw(url)
        val mime = URLConnection.guessContentTypeFromStream(ByteArrayInputStream(bytes))
            ?: if (bytes.size >= 12 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
                bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP") "image/webp" else null
        val extension = when (mime) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/gif" -> "gif"; "image/webp" -> "webp"
            else -> throw IllegalStateException("服务器未返回有效封面图")
        }
        return Image(bytes, requireNotNull(mime), extension)
    }

    suspend fun share(url: String): BrowseCoverShare = withContext(Dispatchers.IO) {
        val image = image(url)
        val folder = File(context.cacheDir, "browse-covers")
        check(folder.isDirectory || folder.mkdirs()) { "无法保存封面图" }
        val file = File(folder, "cover-" + UUID.randomUUID() + "." + image.extension)
        file.writeBytes(image.bytes)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".browse.cover", file)
        BrowseCoverShare(uri.toString(), image.mime)
    }

    suspend fun save(url: String) = withContext(Dispatchers.IO) {
        val image = image(url)
        val name = "PiliPlus_cover_" + UUID.randomUUID() + "." + image.extension
        saveImage(name, image.mime) { it.write(image.bytes) }
    }

    suspend fun savePictures(urls: List<String>) = withContext(Dispatchers.IO) {
        require(urls.isNotEmpty()) { "图片链接无效" }
        val files = mutableListOf<File>()
        try {
            val pictures = urls.map { url ->
                ensureActive()
                val original = replyPictureName(url)
                val image = image(url)
                val name = replyPictureFile(original, image.extension)
                val file = File.createTempFile("reply-", null, context.cacheDir)
                files.add(file)
                file.writeBytes(image.bytes)
                Triple(file, name, image.mime)
            }
            for ((file, name, mime) in pictures) {
                ensureActive()
                saveImage(name, mime) { output ->
                    file.inputStream().use { it.copyTo(output) }
                    ensureActive()
                }
            }
        } finally {
            files.forEach { it.delete() }
        }
    }

    @Suppress("DEPRECATION")
    private fun saveImage(name: String, mime: String, write: (OutputStream) -> Unit) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PiliPlus")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PiliPlus")
                check(folder.isDirectory || folder.mkdirs()) { "无法保存封面图" }
                val target = File(folder, name)
                val file = if (target.exists()) File(folder, "${UUID.randomUUID()}.${target.extension}") else target
                put(MediaStore.Images.Media.DATA, file.absolutePath)
            }
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "无法保存封面图" }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use(write)
            if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null)
        } catch (failure: Exception) {
            try { resolver.delete(uri, null, null) } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }
}

private class BrowseCoverViewModel(private val repository: BrowseCoverRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(BrowseCoverState())
    val state = mutableState.asStateFlow()

    fun act(url: String, share: Boolean) {
        if (mutableState.value.busy) return
        mutableState.value = BrowseCoverState(busy = true)
        viewModelScope.launch {
            try {
                if (share) mutableState.value = BrowseCoverState(share = repository.share(url))
                else { repository.save(url); mutableState.value = BrowseCoverState(saved = true) }
            } catch (cancelled: CancellationException) {
                mutableState.value = BrowseCoverState()
                throw cancelled
            } catch (failure: Exception) {
                mutableState.value = BrowseCoverState(error = failure.message ?: "无法保存封面图")
            }
        }
    }

    fun error(message: String) { mutableState.update { it.copy(error = message) } }
    fun clearResult() { mutableState.update { it.copy(saved = false, share = null) } }

    class Factory(private val repository: BrowseCoverRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(BrowseCoverViewModel::class.java))
            return BrowseCoverViewModel(repository) as T
        }
    }
}

@Composable
fun MediaListCoverDialog(
    raw: kotlinx.serialization.json.JsonObject, api: BiliApiClient, addLater: () -> Unit, onDismiss: () -> Unit,
) {
    val item = BrowseParsers.video(raw)
    BrowseCoverDialog(item.copy(arguments = item.arguments + ("bvid" to raw.str("bv_id"))),
        firstFrame = false, api = api, addLater = addLater, onDismiss = onDismiss)
}

/** Flutter image_save.dart: 200 ms cover reveal, selectable title, watch-later, share and save. */
@Composable
internal fun BrowseCoverDialog(
    item: BrowseItem, firstFrame: Boolean, api: BiliApiClient,
    addLater: () -> Unit, onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val url = if (firstFrame && item.kind == BrowseKind.Live) item.metadata.alternateCover else item.cover
    val repository = remember(api, context.applicationContext) { BrowseCoverRepository(context.applicationContext, api) }
    val factory = remember(repository) { BrowseCoverViewModel.Factory(repository) }
    val vm: BrowseCoverViewModel = viewModel(key = "browse-cover:" + System.identityHashCode(api) + ":" + url, factory = factory)
    val state by vm.state.collectAsStateWithLifecycle()
    var entered by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (entered) 1f else 0f, tween(200), label = "cover-reveal")
    LaunchedEffect(Unit) { entered = true }
    LaunchedEffect(state.saved, state.share) {
        if (state.saved) { vm.clearResult(); onDismiss() }
        state.share?.let { result ->
            try {
                result.launch(context, "封面图")
                vm.clearResult()
                onDismiss()
            } catch (_: Exception) { vm.clearResult(); vm.error("无法分享封面图") }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.act(url, share = false) else vm.error("保存封面图需要存储权限")
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val portrait = item.kind == BrowseKind.Season
            val ratio = if (portrait) .75f else 16f / 9
            val shortestSide = minOf(maxWidth, maxHeight)
            val width = (if (portrait) shortestSide * .8f * ratio - 24.dp else shortestSide - 40.dp).coerceAtLeast(1.dp)
            Card(Modifier.width(width).graphicsLayer { scaleX = scale; scaleY = scale }, shape = RoundedCornerShape(10.dp)) {
                Column {
                    AsyncImage(url, item.title, Modifier.fillMaxWidth().aspectRatio(ratio), contentScale = ContentScale.Crop)
                    Row(Modifier.padding(start = 12.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SelectionContainer(Modifier.weight(1f)) { Text(item.title, fontSize = 14.sp) }
                        if (item.arguments["bvid"].isNullOrEmpty().not() || item.arguments["aid"].isNullOrEmpty().not()) {
                            IconButton(onClick = { onDismiss(); addLater() }, enabled = !state.busy) {
                                Icon(Icons.Outlined.WatchLater, "稍后再看", Modifier.size(20.dp))
                            }
                        }
                        if (url.isNotEmpty()) {
                            IconButton(onClick = { vm.act(url, share = true) }, enabled = !state.busy) {
                                Icon(Icons.Outlined.Share, "分享", Modifier.size(20.dp))
                            }
                            IconButton(onClick = {
                                if (Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(context,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                                    vm.act(url, share = false)
                                } else permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }, enabled = !state.busy) {
                                if (state.busy) CircularProgressIndicator(Modifier.size(20.dp))
                                else Icon(Icons.Outlined.Download, "保存封面图", Modifier.size(20.dp))
                            }
                        }
                    }
                    state.error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}
