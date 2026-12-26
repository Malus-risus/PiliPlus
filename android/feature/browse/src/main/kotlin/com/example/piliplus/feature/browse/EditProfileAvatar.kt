package com.example.piliplus.feature.browse

import android.app.Activity
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.yalantis.ucrop.UCrop
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun isAvatarGif(type: String?, header: ByteArray): Boolean =
    type?.substringBefore(';').equals("image/gif", ignoreCase = true) ||
        header.decodeToString() in setOf("GIF87a", "GIF89a")

@Composable
internal fun rememberAvatarPicker(model: EditProfileViewModel, notice: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var lastTap by remember { mutableLongStateOf(-500L) }
    val crop = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = pending?.let { File(context.cacheDir, it) } ?: return@rememberLauncherForActivityResult
        pending = null
        if (result.resultCode == Activity.RESULT_OK) {
            model.uploadAvatar(file)
        } else {
            file.delete()
            if (result.resultCode == UCrop.RESULT_ERROR) {
                notice(result.data?.let { UCrop.getError(it) }?.message ?: "裁剪失败")
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val gif = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    require(uri.scheme == "content") { "无法读取图片" }
                    val header = ByteArray(6)
                    requireNotNull(resolver.openInputStream(uri)) { "无法读取图片" }.buffered().use {
                        java.io.DataInputStream(it).readFully(header)
                    }
                    isAvatarGif(resolver.getType(uri), header)
                }
                if (gif) {
                    notice("不能选GIF")
                    return@launch
                }
                val options = UCrop.Options().apply {
                    setToolbarTitle("裁剪")
                    setToolbarColor(colors.secondaryContainer.toArgb())
                    setToolbarWidgetColor(colors.onSecondaryContainer.toArgb())
                    setStatusBarLight(colors.surface.luminance() >= .5f)
                    setCircleDimmedLayer(true)
                    setFreeStyleCropEnabled(false)
                    setHideBottomControls(true)
                    setCompressionQuality(90)
                    setMaxBitmapSize(10000)
                }
                val file = File.createTempFile("avatar-", ".jpg", context.cacheDir)
                pending = file.name
                crop.launch(UCrop.of(uri, Uri.fromFile(file)).withAspectRatio(1f, 1f).withOptions(options).getIntent(context))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                pending?.let { File(context.cacheDir, it).delete() }
                pending = null
                notice(failure.message ?: "无法读取图片")
            }
        }
    }
    return {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTap >= 500 && pending == null) {
            lastTap = now
            try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (failure: Exception) {
                notice(failure.message ?: "无法读取图片")
            }
        }
    }
}
