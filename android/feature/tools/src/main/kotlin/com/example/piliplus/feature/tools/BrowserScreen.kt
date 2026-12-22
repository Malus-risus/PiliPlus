package com.example.piliplus.feature.tools

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.example.piliplus.core.designsystem.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BrowserScreen(args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit, webViewCookies: (() -> List<String>)?) {
    val context = LocalContext.current
    var address by rememberSaveable(args["url"]) { mutableStateOf(args["url"] ?: "https://www.bilibili.com") }
    var title by remember { mutableStateOf("浏览网页") }
    var progress by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }
    var external by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var desktop by rememberSaveable { mutableStateOf(args["uaType"] == "pc") }

    fun synchronizeCookies() {
        if (webViewCookies == null) return
        val cookies = CookieManager.getInstance()
        listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid").forEach { name -> cookies.setCookie("https://www.bilibili.com", "$name=; Max-Age=0; Domain=.bilibili.com; Path=/") }
        webViewCookies().forEach { cookie -> cookies.setCookie("https://www.bilibili.com", cookie) }
        cookies.flush()
    }
    fun loadAddress() {
        val normalized = if (address.startsWith("//")) "https:$address" else if (!address.contains("://")) "https://$address" else address
        runCatching { ToolsHttp.httpUri(normalized) }.onSuccess { address = normalized; error = ""; view?.loadUrl(normalized) }.onFailure { error = it.message ?: "网页地址无效" }
    }
    BackHandler(view?.canGoBack() == true) { view?.goBack() }
    Column(Modifier.fillMaxSize()) {
        Text(title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), maxLines = 1, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(address, { address = it }, label = { Text("网页地址") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), trailingIcon = { TextButton(onClick = ::loadAddress) { Text("打开") } })
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = { view?.reload() }) { Text("刷新") }
            TextButton(onClick = { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(title, view?.url ?: address)) }) { Text("复制") }
            TextButton(onClick = { external = view?.url ?: address }) { Text("外部打开") }
            TextButton(onClick = { desktop = !desktop; view?.settings?.userAgentString = if (desktop) DESKTOP_UA else WebSettings.getDefaultUserAgent(context); view?.reload() }) { Text(if (desktop) "移动版" else "桌面版") }
        }
        Row {
            TextButton(onClick = { view?.clearCache(true); view?.clearHistory(); error = "缓存已清理" }) { Text("清理缓存") }
            if (webViewCookies != null) TextButton(onClick = { synchronizeCookies(); view?.reload() }) { Text("同步账号") }
        }
        if (progress < 100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        if (error.isNotBlank()) ToolMessage(error, error = true)
        AndroidView(
            factory = { ctx -> WebView(ctx).apply {
                view = this
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.userAgentString = if (desktop) DESKTOP_UA else WebSettings.getDefaultUserAgent(ctx)
                CookieManager.getInstance().setAcceptCookie(true)
                synchronizeCookies()
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, value: Int) { progress = value }
                    override fun onReceivedTitle(view: WebView?, value: String?) { title = value.orEmpty().ifBlank { "浏览网页" } }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { url?.let { address = it }; error = "" }
                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, failure: WebResourceError?) {
                        if (request?.isForMainFrame == true) { error = failure?.description?.toString() ?: "网页加载失败"; ToolLog.add("WebView", error) }
                    }
                    override fun shouldOverrideUrlLoading(webView: WebView?, request: WebResourceRequest?): Boolean {
                        if (request?.isForMainFrame != true) return false
                        val url = request.url.toString()
                        if (args["inApp"] != "true") {
                            val target = DeepLinkParser.parse(url)
                            if (target != null && target.route != "/webview") { navigate(target.route, target.arguments); return true }
                        }
                        return if (request.url.scheme in setOf("http", "https", "about")) false else { external = url; true }
                    }
                    override fun onPageFinished(view: WebView?, url: String?) { progress = 100; CookieManager.getInstance().flush() }
                }
                setDownloadListener { url, _, _, _, _ -> external = url }
                if (runCatching { ToolsHttp.httpUri(address) }.isSuccess) loadUrl(address) else error = "网页地址无效"
            } },
            modifier = Modifier.fillMaxWidth().weight(1f),
            onRelease = { webView -> webView.stopLoading(); webView.webChromeClient = null; webView.destroy(); view = null },
        )
    }
    external?.let { url ->
        AlertDialog(onDismissRequest = { external = null }, title = { Text("打开外部链接") }, text = { Text(url) },
            confirmButton = { TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { error = "没有能够打开此链接的应用" }
                external = null
            }) { Text("打开") } }, dismissButton = { TextButton(onClick = { external = null }) { Text("取消") } })
    }
}

private const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
