package com.example.piliplus.feature.account

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.Dialog

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun QrTab(state: LoginState, model: LoginViewModel, onNotice: (String) -> Unit) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) model.saveQr(context.contentResolver) else onNotice("保存失败")
    }
    val qr = state.qr
    Text("使用 bilibili 官方 App 扫码登录")
    Spacer(Modifier.height(20.dp))
    Text("剩余有效时间: ${state.remaining} 秒", color = MaterialTheme.colorScheme.primaryFixedDim,
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    Spacer(Modifier.height(5.dp))
    FlowRow(horizontalArrangement = Arrangement.Center) {
        QrAction("刷新二维码", Icons.Filled.Refresh, onClick = model::generateQr)
        QrAction("保存至相册", Icons.Filled.Save, qr != null) {
            if (Build.VERSION.SDK_INT < 29 &&
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else model.saveQr(context.contentResolver)
        }
        QrAction("其他应用打开", Icons.Outlined.OpenInBrowser, qr != null) {
            val url = qr?.url ?: return@QrAction
            val uri = Uri.parse("bilibili://browser?url=" + Uri.encode(url))
            val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            try {
                context.startActivity(Intent.createChooser(intent, null).apply {
                    putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(
                        context.packageName, "${context.packageName}.MainActivity",
                    )))
                })
            } catch (_: Exception) {
                onNotice("没有能够打开此链接的应用")
            }
        }
    }
    when {
        qr != null -> Image(
            qr.image, "哔哩哔哩登录二维码",
            Modifier.size(200.dp).background(Color.White).padding(8.dp), filterQuality = FilterQuality.None,
        )
        state.qrError != null -> {
            Spacer(Modifier.height(40.dp))
            Image(painterResource(R.drawable.login_http_error), null, Modifier.height(200.dp).aspectRatio(716.4612f / 606.00222f))
            Spacer(Modifier.height(30.dp))
            SelectionContainer(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Text(state.qrError, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            }
            FilledTonalButton(onClick = model::generateQr, colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 20f / 255),
                contentColor = MaterialTheme.colorScheme.primary,
            )) { Text("点击重试") }
            Spacer(Modifier.height(40.dp))
        }
        else -> Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.size(60.dp), color = MaterialTheme.colorScheme.secondaryFixedDim)
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(state.status, color = MaterialTheme.colorScheme.secondaryFixedDim)
    Text(qr?.url.orEmpty(), Modifier.clickable(enabled = qr != null) {
        val url = qr?.url ?: return@clickable
        val clip = ClipData.newPlainText("登录二维码", url)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
        onNotice("已复制到剪贴板，可粘贴至已登录的app私信处发送，然后点击已发送的链接打开")
    }.padding(20.dp), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
    LoginHint(TRUST)
    state.saving?.let { label ->
        Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(20.dp))
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun QrAction(title: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title)
    }
}
