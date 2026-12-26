package com.example.piliplus.feature.browse

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal const val REPLY_PICTURE_LIMIT = 9

internal data class ReplyPictureSelection(val uris: List<String>, val notices: List<String>)

internal fun selectReplyPictures(existing: List<String>, picked: List<String?>): ReplyPictureSelection {
    val selected = existing.toMutableList()
    val notices = mutableListOf<String>()
    for (raw in picked) {
        if (selected.size >= REPLY_PICTURE_LIMIT) {
            notices += "最多选择${REPLY_PICTURE_LIMIT}张图片"
            break
        }
        if (raw == null) notices += "无法读取图片" else selected += raw
    }
    return ReplyPictureSelection(selected, notices)
}

@Composable
internal fun ReplyPictureButton(uris: List<String>, onChange: (List<String>) -> Unit, notice: (String) -> Unit) {
    val picker = rememberLauncherForActivityResult(remember {
        ActivityResultContracts.PickMultipleVisualMedia(REPLY_PICTURE_LIMIT)
    }) { picked ->
        val result = selectReplyPictures(uris, picked.map { it.takeIf { uri -> uri.scheme == "content" }?.toString() })
        result.notices.forEach(notice)
        if (result.uris != uris) onChange(result.uris)
    }
    var lastTap by remember { mutableLongStateOf(-500L) }
    ToolbarButton("图片", Icons.Filled.Image) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTap >= 500) {
            lastTap = now
            try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (error: Exception) {
                notice(error.message ?: "无法读取图片")
            }
        }
    }
}

@Composable
internal fun ReplyPicturePreview(uris: List<String>, onCrop: (Int) -> Unit, onChange: (List<String>) -> Unit) {
    if (uris.isEmpty()) return
    var preview by remember(uris) { mutableIntStateOf(-1) }
    val buttonColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .5f)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 15.dp, end = 15.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        uris.forEachIndexed { index, raw ->
            val uri = remember(raw) { Uri.parse(raw).takeIf { it.scheme == "content" } } ?: return@forEachIndexed
            val remove = { onChange(uris.filterIndexed { i, _ -> i != index }) }
            Box {
                AsyncImage(
                    model = uri,
                    contentDescription = "已选图片 " + (index + 1),
                    modifier = Modifier.height(75.dp).widthIn(min = 42.dp).clip(RoundedCornerShape(4.dp))
                        .combinedClickable(onClick = { preview = index }, onLongClick = remove),
                    contentScale = ContentScale.Fit,
                )
                IconButton(
                    onClick = remove,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 5.dp).size(24.dp)
                        .background(buttonColor, RoundedCornerShape(12.dp)),
                ) {
                    Icon(Icons.Filled.Close, "删除图片 " + (index + 1), Modifier.size(14.dp))
                }
                IconButton(
                    onClick = { onCrop(index) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 5.dp).size(24.dp)
                        .background(buttonColor, RoundedCornerShape(12.dp)),
                ) {
                    Icon(Icons.Filled.Edit, "裁剪图片 " + (index + 1), Modifier.size(14.dp))
                }
            }
        }
    }
    if (preview in uris.indices) Dialog(
        onDismissRequest = { preview = -1 },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val pager = rememberPagerState(initialPage = preview) { uris.size }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), overscrollEffect = null) { index ->
                val uri = remember(uris[index]) { Uri.parse(uris[index]).takeIf { it.scheme == "content" } }
                AsyncImage(uri, "图片 " + (index + 1) + "/" + uris.size,
                    Modifier.fillMaxSize().clickable(onClickLabel = "关闭") { preview = -1 }, contentScale = ContentScale.Inside)
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .3f))))
                .navigationBarsPadding().padding(start = 12.dp, top = 8.dp, end = 20.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center) {
                Text("${pager.currentPage + 1}/${uris.size}", color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

internal suspend fun uploadReplyPictures(context: Context, api: BiliApiClient, uris: List<String>): JsonArray {
    require(uris.size <= REPLY_PICTURE_LIMIT) { "最多选择" + REPLY_PICTURE_LIMIT + "张图片" }
    return JsonArray(coroutineScope {
        uris.map { raw -> async(Dispatchers.IO) {
            val uri = Uri.parse(raw)
            require(uri.scheme == "content") { "无法读取图片" }
            val resolver = context.contentResolver
            val mimeType = requireNotNull(resolver.getType(uri)?.substringBefore(';')?.lowercase()) { "无法识别图片格式" }
            require(mimeType.startsWith("image/") && !mimeType.contains('*')) { "不支持的图片格式" }
            val bytes = requireNotNull(resolver.openInputStream(uri)) { "无法读取图片" }.use { it.readBytes() }
            val response = api.upload(
                path = BiliEndpoints.uploadBfs,
                bytes = bytes,
                fileName = "reply." + mimeType.substringAfter('/'),
                fieldName = "file_up",
                parameters = mapOf("category" to "daily", "biz" to "new_dyn"),
                mimeType = mimeType,
            )
            val url = secureImage(response["image_url"]?.toString()?.trim('"').orEmpty())
            val width = (response["image_width"] as? JsonPrimitive)?.intOrNull ?: error("图片上传失败")
            val height = (response["image_height"] as? JsonPrimitive)?.intOrNull ?: error("图片上传失败")
            val size = (response["img_size"] as? JsonPrimitive)?.takeIf { (it.doubleOrNull ?: 0.0) > 0 } ?: error("图片上传失败")
            replyPictureJson(url, width, height, size)
        } }.awaitAll()
    })
}

internal fun replyPictureJson(url: String, width: Int, height: Int, size: JsonPrimitive): JsonObject {
    val safeUrl = secureImage(url)
    require(replyImage(safeUrl) != null && width > 0 && height > 0 && (size.doubleOrNull ?: 0.0) > 0) { "图片上传失败" }
    return buildJsonObject {
        put("img_src", safeUrl)
        put("img_width", width)
        put("img_height", height)
        put("img_size", size)
    }
}
